package app.glaud.sync

import app.glaud.ai.Processor
import app.glaud.ai.Step
import app.glaud.audio.OggOpusReader
import app.glaud.store.Library
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Takes in recordings from paired devices, however they arrive, and says when their notes are ready. */
class Receiver(private val library: Library, private val processor: Processor, private val canSummarize: () -> Boolean = { true }) {
    private fun partFile(id: String) = File(library.audioFile(id).parentFile, "audio.part")
    private fun sizeFile(id: String) = File(library.audioFile(id).parentFile, "audio.size")

    /**
     * Prepares for a recording and returns how much of its audio is already here.
     * @throws IllegalArgumentException if the details make no sense
     */
    @Synchronized
    fun begin(upload: Upload): Long {
        val id = upload.recording.id
        val size = upload.audioBytes
        require(size in 1..MAX_AUDIO)
        if (library.audioFile(id).length() == size) { // refuses ids that are not ids
            // Already here, for example when the sender missed the last reply. Make sure it gets processed.
            if (library.transcript(id) == null) processor.enqueue(id, *steps())
            return size
        }
        if (library.root.usableSpace < size * 2) throw IOException("Not enough free space")
        processor.cancel(id) // it may be busy with an earlier version of a recording that has been continued since
        library.add(upload.recording.copy(durationMs = null, sendToComputer = false, error = null, attempts = 0))
        library.addVoices(upload.voices)
        val part = partFile(id)
        if (sizeFile(id).takeIf { it.exists() }?.readText() != "$size") part.delete()
        sizeFile(id).writeText("$size")
        if (part.length() == size) finish(id, part) // could not be finished last time
        return if (library.audioFile(id).length() == size) size else part.length()
    }

    enum class Reply { Accepted, Unknown, WrongPlace, TooMuch }

    /** Adds audio at [offset], and starts working once everything is here. */
    @Synchronized
    fun append(id: String, offset: Long, bytes: ByteArray): Reply {
        val expected = sizeFile(id).takeIf { it.exists() }?.readText()?.toLongOrNull() ?: return Reply.Unknown
        val part = partFile(id)
        if (offset != part.length()) return Reply.WrongPlace
        if (offset + bytes.size > expected) return Reply.TooMuch
        RandomAccessFile(part, "rw").use { it.seek(offset); it.write(bytes) }
        if (part.length() == expected) finish(id, part)
        return Reply.Accepted
    }

    private fun finish(id: String, part: File) {
        val duration = runCatching { OggOpusReader(part).close(); OggOpusReader.durationMs(part) }.getOrNull()
        if (duration == null) {
            part.delete()
            throw IllegalArgumentException("Not a recording")
        }
        val audio = library.audioFile(id)
        audio.delete()
        if (!part.renameTo(audio)) throw IOException("Could not save the recording")
        sizeFile(id).delete()
        library.update(id) { it.copy(durationMs = duration) }
        processor.enqueue(id, *steps())
    }

    private fun steps() =
        if (library.settings.value.summarizeAutomatically && canSummarize()) arrayOf(Step.Transcribe, Step.Summarize) else arrayOf(Step.Transcribe)

    /** Null if this computer does not have the recording. */
    fun result(id: String): RemoteResult? {
        val recording = library.get(id) ?: return null
        val working = processor.jobs.value.any { it.recordingId == id }
        val transcript = if (working) null else library.transcript(id)
        val done = !working && (transcript != null || recording.error != null)
        return RemoteResult(done, transcript, if (done) library.summary(id) else null, recording.error)
    }

    private companion object {
        const val MAX_AUDIO = 1L shl 30 // about 70 hours
    }
}

/** Empties the relay: new recordings come in, finished notes go back. */
class RelayReceiver(private val relay: Mailbox, private val receiver: Receiver) {
    /** Looks once. Whatever cannot be finished now is still there next time, and does not hold up the rest. */
    fun poll() {
        val files = relay.list()
        var problem: Exception? = null
        fun each(kind: String, handle: (RelayFiles) -> Unit) {
            for (names in RelayFiles.find(files, kind)) {
                try {
                    handle(names)
                } catch (_: DamagedFile) {
                    clear(names, files) // the sender still has the recording and starts over
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Exception) {
                    problem = e
                }
            }
        }
        each("job") { take(it, files) }
        each("taken", ::giveBack)
        problem?.let { throw it }
    }

    private fun take(names: RelayFiles, files: Set<String>) {
        val job = relay.get(names.job) ?: return
        try {
            if (!download(names, Library.JSON.decodeFromString(Upload.serializer(), job.decodeToString()))) return
            relay.put(names.taken, ByteArray(0))
        } catch (_: IllegalArgumentException) { // not a recording, and it never will be
            answer(names, RemoteResult(done = true, error = "The recording could not be read there"))
        }
        clear(names, files - names.taken)
    }

    /** Returns false if a part is missing. Google can take a moment to show new files, so the next look may find it. */
    private fun download(names: RelayFiles, upload: Upload): Boolean {
        require(upload.recording.id == names.id && upload.audioBytes == names.audioBytes)
        var here = receiver.begin(upload)
        while (here < upload.audioBytes) {
            val part = relay.get(names.part(here / RelayFiles.PART_BYTES)) ?: return false
            val rest = part.copyOfRange((here % RelayFiles.PART_BYTES).toInt().coerceAtMost(part.size), part.size)
            if (rest.isEmpty() || receiver.append(names.id, here, rest) != Receiver.Reply.Accepted) throw DamagedFile(IOException("A part does not fit"))
            here += rest.size
        }
        return true
    }

    private fun giveBack(names: RelayFiles) {
        val result = receiver.result(names.id) ?: RemoteResult(done = true, error = "The recording was deleted there")
        if (!result.done) return
        answer(names, result)
        relay.delete(listOf(names.taken))
    }

    private fun answer(names: RelayFiles, result: RemoteResult) =
        relay.put(names.result, Library.JSON.encodeToString(RemoteResult.serializer(), result).encodeToByteArray())

    /** Removes everything about a recording, including what is left of earlier versions of it. */
    private fun clear(names: RelayFiles, files: Set<String>) = relay.delete(files.filter { it.startsWith("${names.id}.") })
}
