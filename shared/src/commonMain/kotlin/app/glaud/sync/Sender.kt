package app.glaud.sync

import app.glaud.data.Pairing
import app.glaud.data.Recording
import app.glaud.data.Transcript
import app.glaud.store.Library
import app.glaud.work.Finished
import app.glaud.work.Step
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/**
 * Hands waiting recordings to the paired computer and collects the notes: directly over any network that connects the
 * two, or else through the relay. The recordings themselves always stay here as well. While the two are at it, both get
 * the folders and voices of the other one.
 *
 * @param findOnNetwork asks the local network where the computer is now, in case its address changed since pairing
 * @param onFinished called when a new transcript or summary has arrived
 * @param onRefused called when the computer has given up on a recording without writing a transcript
 */
class Sender(
    private val library: Library,
    private val findOnNetwork: suspend (Pairing) -> String? = { null },
    private val openRelay: (Pairing) -> Mailbox? = { pairing -> pairing.relay?.let { Relay.open(it, pairing.token) } },
    private val onFinished: (Finished) -> Unit = {},
    private val onRefused: (Recording) -> Unit = {},
    /** How long to wait before asking the computer again whether it is done. Shortened in tests. */
    private val askEvery: Duration = 10.seconds,
) {
    private fun finished() = library.items.value.map { it.recording }.filter { it.durationMs != null }
    private fun waiting(): List<Recording> = finished().filter { it.sendToComputer }

    /** Recordings that the computer has, but that got another name or other pictures since. */
    private fun changed(): List<Recording> = finished().filter { !it.sendToComputer && it.sentDetails != null && it.sentDetails != it.details }

    /**
     * Does what it can within [limit]. Returns false if a recording is still waiting, so try again later. Everything else
     * is not worth waking up for, and goes along the next time.
     */
    suspend fun run(limit: Duration = 8.minutes): Boolean = withContext(Dispatchers.IO) {
        val pairing = library.settings.value.computer ?: return@withContext true
        try {
            val client = SyncClient(pairing)
            val host = runInterruptible { client.findHost() }
                ?: findOnNetwork(pairing)?.let { found -> runInterruptible { client.findHost(listOf(found)) } }
            if (host != null) {
                refresh(pairing, host, runInterruptible { client.hello(host) })
                sendDirectly(client, host, limit)
                runInterruptible { exchange(client, host) }
                for (recording in changed()) runInterruptible { sendDetails(client, host, recording) }
            } else if (waiting().isNotEmpty()) {
                openRelay(pairing)?.let { sendThroughRelay(it) }
            }
        } catch (_: IOException) { // it cannot be reached now
        } catch (_: SerializationException) { // such as an answer from a much newer version
        }
        waiting().isEmpty()
    }

    private fun exchange(client: SyncClient, host: String) {
        val theirs = try {
            client.exchange(host, library.known())
        } catch (_: Refused) {
            return
        }
        library.learn(theirs)
    }

    /** Null if its file is gone or damaged, which must not hold up anything. */
    private fun picture(recording: Recording, name: String): ByteArray? = try {
        library.pictureFile(recording.id, name).readBytes()
    } catch (_: IOException) {
        null
    }

    private fun sendDetails(client: SyncClient, host: String, recording: Recording) {
        val sent = try {
            client.sendDetails(host, recording) { picture(recording, it) }
            recording.details
        } catch (e: Refused) {
            if (e.code == 507) return // a full disk over there, so try again next time
            null // it was deleted there, or that Glaud is too old
        }
        library.update(recording.id) { it.copy(sentDetails = sent) }
    }

    /** Learns where else the computer can be reached, such as through a relay that was set up after pairing. */
    private fun refresh(pairing: Pairing, host: String, hello: Hello) {
        val current = pairing.copy(hosts = (listOf(host) + hello.hosts.ifEmpty { pairing.hosts }).distinct(), relay = hello.relay)
        if (current != pairing) library.updateSettings { if (it.computer == pairing) it.copy(computer = current) else it }
    }

    private suspend fun sendDirectly(client: SyncClient, host: String, limit: Duration) {
        val sent = HashSet<String>()
        val later = HashSet<String>() // they get another chance next time, and must not hold up the others or keep the phone awake
        fun left() = waiting().filter { it.id !in later }
        val started = TimeSource.Monotonic.markNow()
        while (left().isNotEmpty() && started.elapsedNow() < limit) {
            for (recording in left()) {
                try {
                    runInterruptible {
                        if (sent.add(recording.id)) {
                            val picturesSent = client.send(host, recording, library.audioFile(recording.id), library.voices.all.value, library.folders.withGone, { picture(recording, it) }) { stopIfAsked() }
                            // With any other number, changed() sends what is missing the next time.
                            library.update(recording.id) { it.copy(sentDetails = if (picturesSent) recording.details else recording.details - 1) }
                        }
                        save(recording, client.result(host, recording.id))
                    }
                } catch (e: Refused) {
                    // That answer is final. Others, such as for a full disk over there, are not.
                    if (e.code == 400) save(recording, RemoteResult(done = true, error = "The recording could not be read there")) else later += recording.id
                }
            }
            if (left().isNotEmpty()) delay(askEvery)
        }
    }

    private suspend fun sendThroughRelay(relay: Mailbox) {
        val files = runInterruptible { relay.list() }
        for (recording in waiting()) runInterruptible {
            val names = RelayFiles(recording.id, library.audioFile(recording.id).length())
            val answers = listOf(names.transcript, names.result).filter { it in files }
            for (name in answers) {
                val answer = try { relay.get(name) } catch (_: DamagedFile) { null }
                if (answer != null) save(recording, Library.JSON.decodeFromString(RemoteResult.serializer(), answer.decodeToString()))
            }
            relay.delete(answers)
            if (answers.isEmpty() && names.job !in files && names.taken !in files) put(recording, names, relay, files)
        }
    }

    /** Leaves out the parts that arrived in an earlier attempt. */
    private fun put(recording: Recording, names: RelayFiles, relay: Mailbox, files: Set<String>) {
        RandomAccessFile(library.audioFile(recording.id), "r").use { audio ->
            for (offset in 0 until names.audioBytes step RelayFiles.PART_BYTES) {
                stopIfAsked()
                val name = names.part(offset / RelayFiles.PART_BYTES)
                if (name in files) continue
                val part = ByteArray(minOf(RelayFiles.PART_BYTES, names.audioBytes - offset).toInt())
                audio.seek(offset)
                audio.readFully(part)
                relay.put(name, part)
            }
        }
        for (picture in recording.pictures) {
            stopIfAsked()
            val name = names.picture(picture.file)
            if (name !in files) picture(recording, picture.file)?.let { relay.put(name, it) }
        }
        val upload = Upload(recording, names.audioBytes, library.voices.all.value, library.folders.withGone)
        relay.put(names.job, Library.JSON.encodeToString(Upload.serializer(), upload).encodeToByteArray())
        // Nobody says whether the pictures got through. With another number, changed() asks the next time it reaches the computer.
        library.update(recording.id) { it.copy(sentDetails = if (recording.pictures.isEmpty()) recording.details else recording.details - 1) }
    }

    private fun save(recording: Recording, result: RemoteResult) {
        val known = library.writtenTranscript(recording.id)
        library.learn(Known(result.folders, result.voices))
        // Text comes ahead of its speakers. Without them it must not replace what is here, where someone may have a name already.
        val transcript = result.transcript?.takeIf { result.done || known == null || it.speakers.isNotEmpty() }?.let { library.finishTranscript(recording.id, it) }
        fun words(transcript: Transcript?) = transcript?.segments?.joinToString(" ") { it.text }
        val isNew = transcript != null && words(transcript) != words(known) // it comes again with the speakers in it
        if (result.done) {
            result.summary?.let { library.saveSummary(recording.id, it) }
            val computer = library.settings.value.computer?.name ?: "Your computer"
            fun from(error: String?) = error?.let { "$computer: $it" }
            library.update(recording.id) { it.copy(sendToComputer = false, error = from(result.error), summaryError = from(result.summaryError)) }
        }
        when {
            result.summary != null -> onFinished(Finished(recording, Step.Summarize))
            isNew -> onFinished(Finished(recording, Step.Transcribe))
            result.done && transcript == null -> onRefused(recording)
        }
    }

    private fun stopIfAsked() {
        if (Thread.interrupted()) throw InterruptedException()
    }
}
