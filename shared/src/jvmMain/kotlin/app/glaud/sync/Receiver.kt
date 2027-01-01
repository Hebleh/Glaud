package app.glaud.sync

import app.glaud.audio.OggOpusReader
import app.glaud.data.Recording
import app.glaud.data.attempt
import app.glaud.store.Library
import app.glaud.work.Processor
import app.glaud.work.Step
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Takes in recordings from paired devices, however they arrive, and says when their notes are ready. */
class Receiver(private val library: Library, private val processor: Processor) {
    private fun partFile(id: String) = File(library.audioFile(id).parentFile, "audio.part")
    private fun sizeFile(id: String) = File(library.audioFile(id).parentFile, "audio.size")

    /** Learns what the sender knows, and returns what both know now. */
    fun exchange(theirs: Known): Known = library.run {
        learn(theirs)
        known()
    }

    /**
     * Prepares for a recording and returns how much of its audio is already here.
     * @throws IllegalArgumentException if the details make no sense
     */
    @Synchronized
    fun begin(upload: Upload): Long {
        val id = upload.recording.id
        val size = upload.audioBytes
        require(size in 1..MAX_AUDIO)
        val here = library.audioFile(id).length() // refuses ids that are not ids
        library.learn(Known(upload.folders + listOfNotNull(upload.recording.folder), upload.voices))
        if (library.deletedBytes(id) >= size) return size // it stays in the bin, unless it has been continued since
        if (here >= size) {
            // Already here, for example when the sender missed the last reply, or wants it checked for other terms. Make sure
            // it gets processed. A recording only ever grows, so a longer one is not for the sender to replace.
            update(upload.recording)
            val transcript = library.writtenTranscript(id)
            if (transcript == null || library.get(id)?.hasTermsAfter(transcript) == true) processor.enqueue(id, Step.Transcribe)
            return size
        }
        if (library.root.usableSpace < size * 2) throw IOException("Not enough free space")
        processor.cancel(id) // it may be busy with an earlier version of a recording that has been continued since
        val details = (library.get(id) ?: upload.recording).withDetailsFrom(upload.recording)
        library.add(
            upload.recording.copy(
                title = details.title, folder = details.folder, marks = details.marks, removedNotes = details.removedNotes, talking = details.talking,
                pictures = details.pictures, removedPictures = details.removedPictures,
                durationMs = null, sendToComputer = false, received = true, error = null, attempts = 0, sentDetails = null,
            ),
        )
        deleteRemovedPictures(id)
        val part = partFile(id)
        if (sizeFile(id).takeIf { it.exists() }?.readText() != "$size") part.delete()
        sizeFile(id).writeText("$size")
        if (part.length() == size) finish(id, part) // could not be finished last time
        return if (library.audioFile(id).length() == size) size else part.length()
    }

    /** Takes over a new name, another folder, and other notes and pictures. Returns false if the recording is not here. */
    fun update(changed: Recording): Boolean {
        if (library.get(changed.id) == null) return false
        library.folders.learn(listOfNotNull(changed.folder))
        library.update(changed.id) { it.withDetailsFrom(changed) }
        deleteRemovedPictures(changed.id)
        return library.get(changed.id) != null
    }

    private fun deleteRemovedPictures(id: String) {
        for (name in library.get(id)?.removedPictures.orEmpty()) if (Library.isPictureName(name)) library.pictureFile(id, name).delete()
    }

    /** Keeps what was named or added here. A note or picture that was taken out on one of the two stays out. */
    private fun Recording.withDetailsFrom(sender: Recording): Recording {
        val theirs = sender.pictures.filter { Library.isPictureName(it.file) }
        val mine = pictures.filter { own -> Library.isPictureName(own.file) && theirs.none { it.file == own.file } }
        val removed = (removedPictures + sender.removedPictures).distinct()
        val withoutNotes = (removedNotes + sender.removedNotes).distinct()
        return copy(title = if (sender.isNamed) sender.title else title).into(library.folders.current(sender.folder) ?: folder).copy(
            marks = (marks + sender.marks - withoutNotes.toSet()).distinct().sortedBy { it.atMs }, removedNotes = withoutNotes,
            talking = (talking + sender.talking).distinct().sortedBy { it.atMs },
            pictures = (theirs + mine).filter { it.file !in removed }.sortedBy { it.atMs }, removedPictures = removed,
        )
    }

    /** The pictures that a recording mentions, but that are not here. */
    fun missingPictures(id: String): List<String> =
        library.get(id)?.pictures.orEmpty().map { it.file }.filterNot { library.pictureFile(id, it).exists() }

    /** Returns false if the recording does not mention it. */
    fun addPicture(id: String, name: String, content: ByteArray): Boolean {
        if (library.get(id)?.pictures.orEmpty().none { it.file == name }) return false
        library.savePicture(id, name, content)
        return true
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
        Files.move(part.toPath(), library.audioFile(id).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        sizeFile(id).delete()
        library.update(id) { it.copy(durationMs = duration) }
        processor.enqueue(id, Step.Transcribe)
    }

    /** Null if this computer does not have the recording, not even in its bin. The transcript does not wait for the summary. */
    fun result(id: String): RemoteResult? {
        val job = processor.jobs.value.find { it.recordingId == id }
        val recording = library.get(id) ?: return if (library.deletedBytes(id) == 0L) null else {
            val transcript = library.deletedTranscript(id)
            RemoteResult(done = true, transcript, error = if (transcript == null) "The recording was deleted there, or combined with another one" else null)
        }
        if (recording.durationMs == null) return RemoteResult(done = false)
        val transcript = library.writtenTranscript(id)
        val recognized = library.transcript(id)?.speakers.orEmpty().map { it.name }
        val voices = library.voices.all.value.filter { it.name in recognized }
        val done = job == null && (transcript != null || recording.error != null)
        return if (done) RemoteResult(done, transcript, library.summary(id), recording.error, recording.summaryError, voices, library.folders.withGone) else RemoteResult(done, transcript, voices = voices)
    }

    private companion object {
        const val MAX_AUDIO = 1L shl 30 // about 70 hours
    }
}

/** Empties the relay: new recordings come in, finished notes go back. */
class RelayReceiver(private val relay: Mailbox, private val receiver: Receiver) {
    /** The ones whose transcript went back while their summary is still being written. */
    private val halfway = HashSet<String>()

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
            answer(names.result, RemoteResult(done = true, error = "The recording could not be read there"))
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
        for (name in receiver.missingPictures(names.id)) {
            attempt { relay.get(names.picture(name))?.let { receiver.addPicture(names.id, name, it) } } // a transcript never waits for them
        }
        return true
    }

    private fun giveBack(names: RelayFiles) {
        val result = receiver.result(names.id) ?: RemoteResult(done = true, error = "The recording was deleted there")
        if (result.done) {
            answer(names.result, result)
            relay.delete(listOf(names.taken))
            halfway -= names.taken
        } else if (result.transcript != null && names.taken !in halfway) {
            answer(names.transcript, result)
            halfway += names.taken
        }
    }

    private fun answer(name: String, result: RemoteResult) =
        relay.put(name, Library.JSON.encodeToString(RemoteResult.serializer(), result).encodeToByteArray())

    /** Removes everything about a recording, including what is left of earlier versions of it. */
    private fun clear(names: RelayFiles, files: Set<String>) = relay.delete(files.filter { it.startsWith("${names.id}.") })
}
