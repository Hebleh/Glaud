package app.glaud.sync

import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.data.Folder
import app.glaud.data.Pairing
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import app.glaud.data.attempt
import app.glaud.store.Library
import app.glaud.work.FakeLocalModels
import app.glaud.work.Processor
import app.glaud.work.Step
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue

/** The phone and the computer never reach each other here, only the mailbox. */
class RelayTest {
    private class Memory : Mailbox {
        val files = LinkedHashMap<String, ByteArray>()
        var failAfter = Int.MAX_VALUE
        private fun use() { if (failAfter-- <= 0) throw IOException("The network is gone") }
        override fun list() = files.keys.toSet().also { use() }
        override fun put(name: String, data: ByteArray) { use(); files[name] = data }
        override fun get(name: String) = files[name].also { use() }
        override fun delete(names: Collection<String>) { use(); files -= names.toSet() }
    }

    private val root = Files.createTempDirectory("glaud").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val phone = Library(File(root, "phone").apply { mkdirs() })
    private val computer = Library(File(root, "computer").apply { mkdirs() }).apply { updateSettings { it.copy(summarizeAutomatically = true) } }

    private var maySummarize = CompletableDeferred(Unit)
    private val models = object : FakeLocalModels() {
        override suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit) = "A summary".also { maySummarize.await() }
    }

    /** The transcript says how long the audio was, to tell versions of a recording apart. */
    private val processor = Processor(computer, MutableStateFlow(false), scope, { audio, _, _, _, _, _, _ ->
        val seconds = OggOpusReader.durationMs(audio) / 1_000
        Transcript(listOf(Segment(0, 1_000, "$seconds seconds", speaker = 0)), listOf(Speaker(0, voiceprint = listOf(1f, 0f))))
    }) { models }
    private val receiver = Receiver(computer, processor)
    private val identity = ReceiverIdentity(computer.root)
    private val memory = Memory()
    private val refused = ArrayList<String>()

    init {
        // Port 9 answers nobody, so everything has to go through the relay.
        phone.updateSettings { it.copy(computer = Pairing("PC", listOf("127.0.0.1"), 9, identity.fingerprint, identity.token)) }
    }

    @AfterTest
    fun cleanUp() {
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    private fun sealed(box: Mailbox = memory) = SealedMailbox(box, Relay.keyFor(identity.token))
    private fun send(box: Mailbox = memory) = runBlocking { Sender(phone, openRelay = { sealed(box) }, onRefused = { refused += it.id }).run() }
    private fun poll(box: Mailbox = memory) = RelayReceiver(sealed(box), receiver).poll()
    private fun finishWork() = runBlocking { withTimeout(30_000) { processor.jobs.first { it.isEmpty() } } }

    private fun recordOnPhone(seconds: Int, noisy: Boolean = false): String {
        val id = phone.create(RecordingKind.Class).id
        OggOpusWriter(phone.audioFile(id)).use { it.write(sound(seconds, noisy)) }
        phone.update(id) { it.copy(durationMs = seconds * 1_000L, sendToComputer = true) }
        return id
    }

    private fun sound(seconds: Int, noisy: Boolean): ShortArray {
        val random = Random(1)
        return ShortArray(SAMPLE_RATE * seconds) { if (noisy) random.nextInt(-9_000, 9_000).toShort() else 0 }
    }

    @Test
    fun carriesARecordingThereAndTheNotesBack() {
        val id = recordOnPhone(900, noisy = true) // more than one part
        assertFalse(send(), "still waiting for the notes")
        assertTrue(memory.files.keys.count { ".audio-" in it } > 1)
        poll()
        finishWork()
        assertContentEquals(phone.audioFile(id).readBytes(), computer.audioFile(id).readBytes())
        assertFalse(send(), "the notes have not been handed over yet")
        poll()
        assertTrue(send())
        assertEquals("900 seconds", phone.transcript(id)?.segments?.single()?.text)
        assertEquals("A summary", phone.summary(id))
        assertFalse(phone.get(id)!!.sendToComputer)
        assertEquals(emptySet(), memory.files.keys, "nothing stays behind")
    }

    @Test
    fun carriesFoldersBothWays() {
        phone.folders.save(Folder("Bio"))
        phone.folders.save(phone.folders.find("Bio")!!.copy(name = "Biology", terms = listOf("Cima")), instead = "Bio")
        computer.folders.save(Folder("Bio"))
        computer.folders.save(Folder("Chemistry"))
        val old = computer.create(RecordingKind.Class, folder = computer.folders.find("Bio")).id
        computer.folders.learn(listOf(Folder("Bio", changedAtMs = 5)))
        phone.folders.learn(listOf(Folder("Bio", changedAtMs = System.currentTimeMillis() + 1_000, goneTo = "Biology")))
        val id = recordOnPhone(3)
        phone.update(id) { it.into(phone.folders.find("Biology")) }
        send()
        poll()
        finishWork()
        poll()
        assertTrue(send())
        for (now in listOf(phone, computer)) assertEquals(listOf("Biology", "Chemistry"), now.folders.all.value.map { it.name })
        assertEquals(listOf("Cima"), computer.get(id)?.terms)
        assertEquals("Biology", computer.get(old)?.folder?.name)
    }

    @Test
    fun carriesPicturesToo() {
        val id = recordOnPhone(3)
        val here = phone.addPicture(id, byteArrayOf(1, 2, 3), "jpg", atMs = 1_000, takenAtMs = null)
        val gone = phone.addPicture(id, byteArrayOf(4), "png", atMs = 2_000, takenAtMs = null)
        phone.pictureFile(id, gone.file).delete()
        send()
        assertTrue(memory.files.keys.all { Regex("[0-9a-z-]{1,64}\\.[0-9a-z-]{1,64}").matches(it) }, "the script refuses other names: ${memory.files.keys}")
        poll()
        finishWork()
        poll()
        assertTrue(send(), "a picture that is gone holds up nothing")
        assertContentEquals(byteArrayOf(1, 2, 3), computer.pictureFile(id, here.file).readBytes())
        assertEquals(listOf(here, gone), computer.get(id)?.pictures)
        assertNotEquals(phone.get(id)!!.details, phone.get(id)!!.sentDetails, "as soon as it reaches the computer itself, it asks what is missing there")
        assertEquals("3 seconds", phone.transcript(id)?.segments?.single()?.text)
        assertEquals(emptySet(), memory.files.keys)
    }

    /** The computer sends its text ahead of the speakers, and somebody may have named one on the phone already. */
    @Test
    fun textWithoutSpeakersDoesNotCostAName() {
        val id = recordOnPhone(3)
        val voice = Speaker(0, voiceprint = listOf(1f, 0f))
        phone.saveTranscript(id, Transcript(listOf(Segment(0, 1_000, "Hello", speaker = 0)), listOf(voice.copy(name = "Dr. Lee"))))
        val names = RelayFiles(id, phone.audioFile(id).length())
        fun answer(name: String, result: RemoteResult) = sealed().put(name, Library.JSON.encodeToString(RemoteResult.serializer(), result).encodeToByteArray())
        answer(names.transcript, RemoteResult(done = false, Transcript(listOf(Segment(0, 1_000, "Hello there")))))
        assertFalse(send())
        assertEquals("Dr. Lee", phone.transcript(id)?.speakers?.single()?.name)
        answer(names.result, RemoteResult(done = true, Transcript(listOf(Segment(0, 1_000, "Hello there", speaker = 0)), listOf(voice))))
        assertTrue(send())
        assertEquals("Hello there", phone.transcript(id)?.segments?.single()?.text)
        assertEquals("Dr. Lee", phone.transcript(id)?.speakers?.single()?.name)
    }

    @Test
    fun theTranscriptDoesNotWaitForTheSummary() {
        maySummarize = CompletableDeferred()
        val id = recordOnPhone(3)
        val computerSide = RelayReceiver(sealed(), receiver)
        send()
        computerSide.poll()
        runBlocking { withTimeout(30_000) { processor.jobs.first { jobs -> jobs.single().step == Step.Summarize } } }
        computerSide.poll()
        assertFalse(send(), "the summary is still missing")
        assertEquals("3 seconds", phone.transcript(id)?.segments?.single()?.text)
        assertNull(phone.summary(id))
        computerSide.poll()
        assertEquals(1, memory.files.size, "the transcript is not sent again: ${memory.files.keys}")
        assertFalse(send(), "and the recording is not either")
        assertEquals(1, memory.files.size)
        maySummarize.complete(Unit)
        finishWork()
        computerSide.poll()
        assertTrue(send())
        assertEquals("A summary", phone.summary(id))
        assertEquals(emptySet(), memory.files.keys)
    }

    @Test
    fun neitherTheMailboxNorAnyoneElseCanReadOrChangeAnything() {
        val id = recordOnPhone(2)
        phone.update(id) { it.copy(title = "Very private") }
        send()
        val audio = phone.audioFile(id).readBytes()
        for ((name, data) in memory.files) {
            assertFalse("Very private" in String(data, Charsets.ISO_8859_1))
            assertFalse(String(audio, Charsets.ISO_8859_1).take(200) in String(data, Charsets.ISO_8859_1))
            assertFalse(name.contains("private"))
        }
        val job = memory.files.keys.single { ".job-" in it }
        val part = memory.files.keys.single { ".audio-" in it }
        assertFailsWith<DamagedFile> { SealedMailbox(memory, Relay.keyFor("another token")).get(job) }
        assertFailsWith<DamagedFile> { memory.files["$id.job-1"] = memory.files[job]!!; sealed().get("$id.job-1") } // passed off as another
        memory.files[part] = memory.files[part]!!.also { it[40]++ }
        poll() // notices, and asks for all of it again
        assertNull(computer.get(id)?.durationMs)
        assertEquals(emptySet(), memory.files.keys)
        send(); poll(); finishWork(); poll()
        assertTrue(send())
    }

    @Test
    fun survivesTheNetworkFailingAtEveryStep() {
        val id = recordOnPhone(900, noisy = true)
        var done = false
        for (attempt in 0 until 200) {
            memory.failAfter = attempt % 7
            done = send()
            memory.failAfter = attempt / 2 % 7
            attempt { poll() }
            finishWork()
            if (done) break
        }
        assertTrue(done)
        assertEquals("900 seconds", phone.transcript(id)?.segments?.single()?.text)
        assertContentEquals(phone.audioFile(id).readBytes(), computer.audioFile(id).readBytes())
    }

    @Test
    fun aRecordingContinuedAfterSendingIsTranscribedInFull() {
        val id = recordOnPhone(5)
        send(); poll(); finishWork() // the computer has the first version, and its notes are on the way back
        OggOpusWriter.append(phone.audioFile(id)).use { it.write(sound(5, noisy = false)) }
        phone.update(id) { it.copy(durationMs = 10_000, sendToComputer = true) }
        poll(); send(); poll(); finishWork(); poll()
        assertTrue(send())
        assertEquals("10 seconds", phone.transcript(id)?.segments?.single()?.text)
        send(); poll()
        assertEquals(emptySet(), memory.files.keys.filterNot { ".result-" in it }.toSet())
    }

    @Test
    fun oneBadRecordingDoesNotHoldUpTheRest() {
        val bad = recordOnPhone(2)
        phone.audioFile(bad).writeText("not audio at all")
        val good = recordOnPhone(3)
        send(); poll(); finishWork(); poll()
        assertTrue(send())
        assertEquals("3 seconds", phone.transcript(good)?.segments?.single()?.text)
        assertEquals(listOf(bad), refused, "the phone has to do this one itself")
        assertTrue("could not be read" in phone.get(bad)!!.error!!)
    }

    @Test
    fun keepsTheNamesGivenOnThePhone() {
        val id = recordOnPhone(2)
        phone.saveTranscript(id, Transcript(emptyList(), listOf(Speaker(3, "Dr. Lee", listOf(0.9f, 0.1f)), Speaker(4, "Ana", listOf(0f, 1f)))))
        send(); poll(); finishWork(); poll()
        assertTrue(send())
        assertEquals("Dr. Lee", phone.transcript(id)?.speakers?.single()?.name)
    }

    @Test
    fun recognizesTheAddressGoogleShows() {
        val id = "AKfycbx" + "a1_-".repeat(16)
        assertEquals(id, ScriptMailbox.deploymentIn(" https://script.google.com/macros/s/$id/exec\n"))
        assertEquals(id, ScriptMailbox.deploymentIn("https://script.google.com/a/macros/school.edu/s/$id/exec"))
        assertNull(ScriptMailbox.deploymentIn("https://script.google.com/home/projects/$id/edit"))
        assertNull(ScriptMailbox.deploymentIn("https://evil.example/macros/s/$id/exec"))
        assertNull(ScriptMailbox.deploymentIn("https://script.google.com/macros/s/$id/dev"), "the test address asks for a sign-in")
    }

    /** The real script from `relay/`, on a stand-in for Google that answers with the same detours. */
    @Test
    fun worksWithTheRealScript() {
        val node = System.getenv("PATH").split(File.pathSeparator).flatMap { listOf(File(it, "node"), File(it, "node.exe")) }.find { it.isFile }
        assumeTrue("Node.js is not installed", node != null)
        val server = ProcessBuilder(node!!.path, "../relay/test/serve.mjs", Relay.secretFor(identity.token)).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val address = assertNotNull(server.inputStream.bufferedReader().readLine())
            val script = ScriptMailbox(address, Relay.secretFor(identity.token))
            val id = recordOnPhone(900, noisy = true)
            send(script)
            assertEquals(3, script.list().size)
            poll(script)
            finishWork()
            assertContentEquals(phone.audioFile(id).readBytes(), computer.audioFile(id).readBytes())
            poll(script)
            assertTrue(send(script))
            assertEquals("A summary", phone.summary(id))
            assertEquals(emptySet(), script.list())
            val stranger = assertFailsWith<IOException> { ScriptMailbox(address, Relay.secretFor("another token")).list() }
            assertTrue("another secret" in stranger.message!!)
        } finally {
            server.outputStream.close() // it stops by itself
        }
    }
}
