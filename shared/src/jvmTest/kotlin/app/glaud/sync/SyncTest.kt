package app.glaud.sync

import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.data.Folder
import app.glaud.data.KnownVoice
import app.glaud.data.Mark
import app.glaud.data.Pairing
import app.glaud.data.Person
import app.glaud.data.Picture
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Role
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Talking
import app.glaud.data.Transcript
import app.glaud.data.defaultTitle
import app.glaud.store.Library
import app.glaud.work.FakeLocalModels
import app.glaud.work.Finished
import app.glaud.work.Processor
import app.glaud.work.Step
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A real HTTPS round trip, on the loopback address only. */
class SyncTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val phone = Library(File(root, "phone").apply { mkdirs() })
    private val computer = Library(File(root, "computer").apply { mkdirs() }).apply { updateSettings { it.copy(summarizeAutomatically = true) } }
    private val loopback = InetAddress.getLoopbackAddress()

    private var maySummarize = CompletableDeferred(Unit)
    private var speakers = emptyList<Speaker>()
    private val models = object : FakeLocalModels() {
        override suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit) = "A summary".also { maySummarize.await() }
    }
    private val processor = Processor(computer, MutableStateFlow(false), scope, { _, _, _, _, _, _, _ -> Transcript(listOf(Segment(0, 1_000, "Hello from the computer", speakers.firstOrNull()?.id)), speakers) }) { models }
    private val identity = ReceiverIdentity(computer.root)
    private val server = SyncServer(Receiver(computer, processor), identity, bind = loopback, port = 0, announce = false)
    private val pairing = server.pairing().copy(hosts = listOf("127.0.0.1"))

    @AfterTest
    fun cleanUp() {
        server.close()
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    private fun sender(onFinished: (Finished) -> Unit = {}, onRefused: (Recording) -> Unit = {}) =
        Sender(phone, onFinished = onFinished, onRefused = onRefused, askEvery = 100.milliseconds)

    private fun recordOnPhone(seconds: Int): String {
        val id = phone.create(RecordingKind.Class).id
        val random = Random(1)
        OggOpusWriter(phone.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * seconds) { random.nextInt(-9_000, 9_000).toShort() }) }
        phone.update(id) { it.copy(title = "Biology 101", durationMs = seconds * 1_000L) }
        return id
    }

    @Test
    fun pairingLinkRoundTripsAndRejectsJunk() {
        val original = pairing.copy(name = "Ana's PC & more", hosts = listOf("192.168.1.5", "100.101.1.2", "my-mac.tail1234.ts.net"))
        assertEquals(original, Pairing.parse(original.toLink()))
        assertNull(Pairing.parse("https://example.com"))
        assertNull(Pairing.parse("glaud://pair?n=x&h=evil/path&p=1&f=00&t=short"))
    }

    @Test
    fun sendsARecordingAndGetsTheResultBack() = runBlocking {
        val id = recordOnPhone(600) // more than one chunk
        val client = SyncClient(pairing)
        val host = assertNotNull(client.findHost(listOf("127.0.0.9")))
        client.send(host, phone.get(id)!!, phone.audioFile(id), listOf(KnownVoice("Dr. Lee", listOf(1f))))
        withTimeout(30_000) { processor.jobs.first { it.isEmpty() } }
        val result = client.result(host, id)
        assertTrue(result.done)
        assertEquals("Hello from the computer", result.transcript?.segments?.single()?.text)
        assertEquals("A summary", result.summary)
        assertContentEquals(phone.audioFile(id).readBytes(), computer.audioFile(id).readBytes())
        assertEquals("Biology 101", computer.get(id)?.title)
        assertEquals("Dr. Lee", computer.voices.all.value.single().name)
        assertTrue(client.send(host, phone.get(id)!!, phone.audioFile(id), listOf(KnownVoice("Ana", listOf(0f, 1f))))) // sending twice is harmless
        assertEquals(setOf("Dr. Lee", "Ana"), computer.voices.all.value.map { it.name }.toSet())
    }

    @Test
    fun aVoiceThatTheComputerKnowsHasANameOnThePhoneToo() = runBlocking {
        speakers = listOf(Speaker(0, voiceprint = listOf(1f, 0f)))
        computer.voices.learn(listOf(KnownVoice("Dr. Lee", listOf(0.9f, 0.1f)), KnownVoice("Ana", listOf(0f, 1f))))
        val older = recordOnPhone(1).also { phone.finishTranscript(it, Transcript(emptyList(), listOf(Speaker(0, voiceprint = listOf(0.8f, 0.2f))))) }
        val id = recordOnPhone(2)
        phone.update(id) { it.copy(sendToComputer = true) }
        phone.updateSettings { it.copy(computer = pairing) }
        assertTrue(sender().run())
        for (recording in listOf(id, older)) assertEquals("Dr. Lee", phone.transcript(recording)?.speakers?.single()?.name)
        assertNull(phone.writtenTranscript(id)?.speakers?.single()?.name, "nobody said so about this recording")
        assertEquals(setOf("Dr. Lee", "Ana"), phone.voices.all.value.map { it.name }.toSet())
    }

    @Test
    fun aComputerWithoutASummaryModelStillReturnsTheTranscript() = runBlocking {
        models.ready.value = false
        val id = recordOnPhone(2)
        val client = SyncClient(pairing)
        client.send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList())
        withTimeout(30_000) { processor.jobs.first { it.isEmpty() } }
        val result = client.result("127.0.0.1", id)
        assertTrue(result.done && result.transcript != null)
        assertNull(result.summary)
        assertNull(result.error)
    }

    @Test
    fun theTranscriptDoesNotWaitForTheSummary() = runBlocking {
        maySummarize = CompletableDeferred()
        val id = recordOnPhone(2)
        phone.update(id) { it.copy(sendToComputer = true) }
        phone.updateSettings { it.copy(computer = pairing) }
        SyncClient(pairing).send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList())
        withTimeout(30.seconds) { processor.jobs.first { jobs -> jobs.single().step == Step.Summarize } }
        val news = ArrayList<Finished>()
        val sending = scope.launch { sender(onFinished = news::add).run() }
        withTimeout(30.seconds) { phone.items.first { it.single().hasTranscript } }
        assertEquals("Hello from the computer", phone.transcript(id)?.segments?.single()?.text)
        assertTrue(phone.get(id)!!.sendToComputer, "still waiting for the summary")
        sending.cancel()
        maySummarize.complete(Unit)
        withTimeout(30.seconds) { processor.jobs.first { it.isEmpty() } }
        assertTrue(sender(onFinished = news::add).run())
        assertEquals("A summary", phone.summary(id))
        assertEquals(listOf(Step.Transcribe, Step.Summarize), news.map { it.step })
    }

    @Test
    fun textGoesBackWhileSpeakersAreStillRunning() {
        val id = computer.create(RecordingKind.Class).id
        computer.update(id) { it.copy(durationMs = 1_000) }
        val text = Transcript(listOf(Segment(0, 1_000, "Words so far")))
        computer.saveTranscript(id, text)
        val paused = Processor(computer, MutableStateFlow(true), scope, { _, _, _, _, _, _, _ -> text }) { models }
        paused.enqueue(id, Step.Transcribe)
        val result = Receiver(computer, paused).result(id)
        assertFalse(result!!.done)
        assertEquals(text, result.transcript)
        paused.cancel(id)
    }

    @Test
    fun picturesAndNewNamesTravelAlong() = runBlocking {
        val id = recordOnPhone(2)
        val board = phone.addPicture(id, byteArrayOf(1, 2, 3), "jpg", atMs = 1_000, takenAtMs = 5)
        phone.update(id) { it.copy(sendToComputer = true) }
        phone.updateSettings { it.copy(computer = pairing) }
        withTimeout(30.seconds) { assertTrue(sender().run()) }
        assertEquals(listOf(board), computer.get(id)?.pictures)
        assertContentEquals(byteArrayOf(1, 2, 3), computer.pictureFile(id, board.file).readBytes())

        // Later, both devices get a picture, and the phone a new name.
        val mine = computer.addPicture(id, byteArrayOf(9), "png", atMs = 500, takenAtMs = null)
        val slide = phone.addPicture(id, byteArrayOf(4, 5), "png", atMs = 1_500, takenAtMs = null)
        phone.update(id) { it.copy(title = "Photosynthesis") }
        assertTrue(sender().run())
        assertEquals("Photosynthesis", computer.get(id)?.title)
        assertEquals(listOf(mine, board, slide), computer.get(id)?.pictures)
        assertContentEquals(byteArrayOf(4, 5), computer.pictureFile(id, slide.file).readBytes())
        assertEquals("Hello from the computer", computer.transcript(id)?.segments?.single()?.text)

        // Only what somebody took out goes over there as well, and not what the phone has lost.
        phone.removePicture(id, board.file)
        phone.update(id) { it.copy(pictures = emptyList()) }
        assertTrue(sender().run())
        assertEquals(listOf(mine, slide), computer.get(id)?.pictures)
        assertFalse(computer.pictureFile(id, board.file).exists())
        assertTrue(computer.pictureFile(id, slide.file).exists())
        phone.update(id) { it.copy(pictures = listOf(slide), title = "Photosynthesis II") }
        computer.removePicture(id, slide.file)
        assertTrue(sender().run())
        assertEquals("Photosynthesis II" to listOf(mine), computer.get(id)?.let { it.title to it.pictures }, "taken out on the computer, so it does not come back")

        // Whoever deletes it on the computer does not want it back because of a new name.
        computer.delete(id)
        phone.update(id) { it.copy(title = "Biology") }
        assertTrue(sender().run())
        assertNull(computer.get(id))
        assertNull(phone.get(id)!!.sentDetails)
    }

    /** Such as one that became part of another one there, while the phone was still waiting for its text. */
    @Test
    fun aRecordingInTheBinOfTheComputerStaysThere() = runBlocking {
        phone.updateSettings { it.copy(computer = pairing) }
        val refused = ArrayList<String>()
        fun arrive(seconds: Int): String {
            val id = recordOnPhone(seconds)
            phone.update(id) { it.copy(sendToComputer = true) }
            SyncClient(pairing).send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList())
            runBlocking { withTimeout(30.seconds) { processor.jobs.first { it.isEmpty() } } }
            return id
        }
        val (finished, unfinished) = arrive(2) to arrive(3)
        File(computer.audioFile(unfinished).parentFile, "transcript.json").delete()
        for (id in listOf(finished, unfinished)) computer.delete(id)
        assertTrue(sender(onRefused = { refused += it.id }).run())
        assertTrue(computer.items.value.isEmpty())
        assertEquals("Hello from the computer", phone.transcript(finished)?.segments?.single()?.text)
        assertTrue("combined" in phone.get(unfinished)?.error.orEmpty())
        assertEquals(listOf(unfinished), refused, "so the phone writes it")

        // It went on after that, so there is something new.
        OggOpusWriter.append(phone.audioFile(finished)).use { it.write(ShortArray(SAMPLE_RATE * 3)) }
        phone.update(finished) { it.copy(durationMs = 5_000, sendToComputer = true) }
        assertTrue(sender().run())
        assertTrue(computer.get(finished)?.durationMs in 5_000L..5_040L)
    }

    @Test
    fun termsTravelAlongAndTheComputerWritesItAgainWhenAsked() {
        val id = recordOnPhone(2)
        val client = SyncClient(pairing)
        fun termsAfterSending(): List<String>? {
            client.send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList())
            runBlocking { withTimeout(30.seconds) { processor.jobs.first { it.isEmpty() } } }
            return client.result("127.0.0.1", id).transcript?.terms
        }
        assertEquals(emptyList(), termsAfterSending())
        phone.folders.save(Folder("Biology 101", terms = listOf("Cima")))
        client.sendDetails("127.0.0.1", phone.get(id)!!) { null }
        assertEquals(listOf("Cima"), computer.get(id)?.terms)
        assertEquals(listOf("Cima"), computer.folders.find("Biology 101")?.terms)
        assertEquals(emptyList(), computer.transcript(id)?.terms)
        assertEquals(listOf("Cima"), termsAfterSending())

        computer.folders.save(computer.folders.find("Biology 101")!!.copy(terms = listOf("Cima", "rubisco")))
        client.sendDetails("127.0.0.1", phone.get(id)!!) { null }
        assertEquals(listOf("Cima", "rubisco"), computer.get(id)?.terms, "typed there, and later")
        client.sendDetails("127.0.0.1", phone.get(id)!!.copy(folder = null)) { null }
        assertEquals("Biology 101", computer.get(id)?.folder?.name)
    }

    /** No recording has to be on its way for that. */
    @Test
    fun foldersAndVoicesAreTheSameOnBothAfterwards() = runBlocking {
        phone.updateSettings { it.copy(computer = pairing) }
        computer.folders.save(Folder("Chemistry", people = listOf(Person("Dr. Lee", Role.Professor))))
        computer.voices.learn(listOf(KnownVoice("Dr. Lee", listOf(1f, 0f), 5)))
        phone.folders.save(Folder("Bio", group = "3", people = listOf(Person("Ana", Role.Member))))
        phone.voices.learn(listOf(KnownVoice("Ana", listOf(0f, 1f), 5)))
        fun meet() {
            assertTrue(runBlocking { sender().run() })
            assertEquals(phone.folders.withGone, computer.folders.withGone)
            assertEquals(phone.voices.withForgotten.toSet(), computer.voices.withForgotten.toSet())
        }
        meet()
        assertEquals(listOf("Bio", "Chemistry"), phone.folders.all.value.map { it.name })
        assertEquals(setOf("Ana", "Dr. Lee"), phone.voices.all.value.map { it.name }.toSet())

        val there = computer.create(RecordingKind.Class, folder = computer.folders.find("Bio")).id
        phone.folders.save(phone.folders.find("Bio")!!.copy(name = "Biology"), instead = "Bio")
        phone.voices.forget("Dr. Lee")
        computer.folders.delete("Chemistry")
        meet()
        assertEquals("Biology" to "3", computer.get(there)?.let { it.title to it.folder?.group })
        assertEquals(listOf("Biology"), phone.folders.all.value.map { it.name })
        assertEquals(listOf("Ana"), computer.voices.all.value.map { it.name })
        assertNull(computer.voices.all.value.find { it.voiceprint == listOf(1f, 0f) })
    }

    @Test
    fun notesFromBothDevicesComeTogether() = runBlocking {
        val id = recordOnPhone(2)
        phone.update(id) { it.copy(marks = listOf(Mark(500)), talking = listOf(Talking(900, "Ana")), sendToComputer = true) }
        phone.writeNote(id, 1_000, "Rom 4B")
        phone.writeNote(id, 0, "Bring the poster")
        phone.updateSettings { it.copy(computer = pairing) }
        assertTrue(sender().run())
        assertEquals(phone.get(id)?.let { it.marks to it.talking }, computer.get(id)?.let { it.marks to it.talking })

        computer.writeNote(id, 0, "Ask about the exam")
        computer.writeNote(id, 1_000, "Room 4B", instead = Mark(1_000, "Rom 4B"))
        phone.writeNote(id, 0, "", instead = Mark(0, "Bring the poster"))
        phone.writeNote(id, 2_000, "Chapter 5")
        assertTrue(sender().run())
        assertEquals(listOf(Mark(0, "Ask about the exam"), Mark(500), Mark(1_000, "Room 4B"), Mark(2_000, "Chapter 5")), computer.get(id)?.marks)
    }

    @Test
    fun aNameThatGlaudCameUpWithReplacesNone() {
        val client = SyncClient(pairing)
        phone.folders.save(Folder("Biology"))
        val id = recordOnPhone(2)
        phone.update(id) { it.copy(title = defaultTitle(it.kind, it.createdAt)).into(phone.folders.find("Biology")) }
        client.send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList())
        assertEquals("Biology", computer.get(id)?.title)
        computer.update(id) { it.copy(title = "Enzymes") }
        client.sendDetails("127.0.0.1", phone.get(id)!!.copy(marks = listOf(Mark(0, "Exam")))) { null }
        assertEquals("Enzymes", computer.get(id)?.title)
        client.sendDetails("127.0.0.1", phone.get(id)!!.copy(title = "Photosynthesis")) { null }
        assertEquals("Photosynthesis" to "Biology", computer.get(id)?.let { it.title to it.folder?.name })
    }

    @Test
    fun keepsTheNameThatItGotOnTheComputer() {
        val id = recordOnPhone(2)
        phone.update(id) { it.copy(title = defaultTitle(it.kind, java.time.Instant.ofEpochMilli(it.createdAtMs))) }
        val client = SyncClient(pairing)
        client.send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList())
        computer.update(id) { it.copy(title = "Biology") }
        client.sendDetails("127.0.0.1", phone.get(id)!!) { null }
        assertEquals("Biology", computer.get(id)?.title)
    }

    @Test
    fun aRemovedPictureIsAlsoGoneAfterTheRecordingWasContinued() {
        val id = recordOnPhone(2)
        val picture = phone.addPicture(id, byteArrayOf(1, 2, 3), "jpg", atMs = 1_000, takenAtMs = null)
        val receiver = Receiver(computer, processor)
        fun send() {
            val audio = phone.audioFile(id).readBytes()
            assertEquals(0, receiver.begin(Upload(phone.get(id)!!, audio.size.toLong(), emptyList())))
            for (name in receiver.missingPictures(id)) receiver.addPicture(id, name, phone.pictureFile(id, name).readBytes())
            assertEquals(Receiver.Reply.Accepted, receiver.append(id, 0, audio))
        }
        send()
        assertTrue(computer.pictureFile(id, picture.file).exists())
        val noise = Random(2)
        OggOpusWriter(phone.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * 6) { noise.nextInt(-3_000, 3_000).toShort() }) } // longer than before
        phone.removePicture(id, picture.file)
        send()
        assertEquals(emptyList(), computer.get(id)?.pictures)
        assertFalse(computer.pictureFile(id, picture.file).exists())
    }

    /** One recording is over there already, and the other one still has to get there. Both have a picture that cannot be read. */
    @Test
    fun aBrokenPictureHoldsUpNothing() = runBlocking {
        phone.updateSettings { it.copy(computer = pairing) }
        val old = recordOnPhone(2)
        SyncClient(pairing).send("127.0.0.1", phone.get(old)!!, phone.audioFile(old), emptyList())
        phone.update(old) { it.copy(sentDetails = it.details) }
        val new = recordOnPhone(3)
        phone.update(new) { it.copy(sendToComputer = true) }
        for (id in listOf(old, new)) {
            val picture = phone.addPicture(id, byteArrayOf(1), "jpg", atMs = 0, takenAtMs = null)
            phone.pictureFile(id, picture.file).run { delete(); mkdir() }
        }
        withTimeout(30.seconds) { assertTrue(sender().run()) }
        assertEquals("Hello from the computer", phone.transcript(new)?.segments?.single()?.text)
        assertEquals(1, computer.get(old)?.pictures?.size)
    }

    @Test
    fun aComputerThatRefusesAPictureStillReturnsTheTranscript() = runBlocking {
        val id = recordOnPhone(2)
        phone.addPicture(id, byteArrayOf(1), "jpg", atMs = 0, takenAtMs = null)
        phone.update(id) { it.copy(sendToComputer = true) }
        phone.updateSettings { it.copy(computer = pairing) }
        File(computer.root, "recordings/$id").mkdirs()
        File(computer.root, "recordings/$id/pictures").writeText("in the way") // stands in for a disk that refuses everything
        withTimeout(30.seconds) { assertTrue(sender().run()) }
        assertEquals("Hello from the computer", phone.transcript(id)?.segments?.single()?.text)
        assertTrue(File(computer.root, "recordings/$id/pictures").delete())
        assertTrue(sender().run())
        val picture = phone.get(id)!!.pictures.single()
        assertContentEquals(byteArrayOf(1), computer.pictureFile(id, picture.file).readBytes())
    }

    @Test
    fun strangePicturesAreNotAccepted() {
        val id = recordOnPhone(2)
        val client = SyncClient(pairing)
        val odd = phone.get(id)!!.copy(pictures = listOf(Picture("../../settings.json", 0), Picture("20260901-090000-abcd.jpg", 0)))
        client.send("127.0.0.1", odd, phone.audioFile(id), emptyList())
        assertEquals(listOf("20260901-090000-abcd.jpg"), computer.get(id)?.pictures?.map { it.file })
        assertNotNull(computer.get(id)?.durationMs, "the recording itself arrives anyway")
    }

    @Test
    fun continuesAnInterruptedUpload() {
        val id = recordOnPhone(600)
        val client = SyncClient(pairing)
        class Dropped : Exception()
        assertFailsWith<Dropped> { client.send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList()) { throw Dropped() } }
        assertNull(computer.get(id)?.durationMs)
        val progress = ArrayList<Float>()
        client.send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList()) { progress += it }
        assertTrue(progress.first() > 0.4f, "should not start from zero: $progress")
        assertContentEquals(phone.audioFile(id).readBytes(), computer.audioFile(id).readBytes())
    }

    @Test
    fun neverReplacesALongerRecording() {
        val id = recordOnPhone(2)
        val client = SyncClient(pairing)
        client.send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList())
        assertTrue(computer.get(id)!!.received)
        OggOpusWriter.append(computer.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * 5)) }
        val longer = computer.audioFile(id).readBytes()
        client.send("127.0.0.1", phone.get(id)!!, phone.audioFile(id), emptyList())
        assertContentEquals(longer, computer.audioFile(id).readBytes())
    }

    @Test
    fun oneRefusedRecordingDoesNotHoldUpTheOthers() = runBlocking {
        val damaged = phone.create(RecordingKind.Class).id
        phone.audioFile(damaged).writeText("not audio")
        phone.update(damaged) { it.copy(durationMs = 1_000, sendToComputer = true) }
        val good = recordOnPhone(2)
        phone.update(good) { it.copy(sendToComputer = true) }
        phone.updateSettings { it.copy(computer = pairing) }
        val refused = MutableStateFlow(emptyList<String>())
        val sending = scope.launch { sender(onRefused = { recording -> refused.update { it + recording.id } }).run() }
        withTimeout(30.seconds) {
            phone.items.first { items -> items.single { it.recording.id == good }.hasTranscript }
            refused.first { it.isNotEmpty() }
        }
        sending.cancel()
        assertEquals(listOf(damaged), refused.value)
        assertEquals("not audio", phone.audioFile(damaged).readText())
        assertFalse(phone.get(damaged)!!.sendToComputer)
    }

    @Test
    fun refusesStrangersAndImpostors() {
        assertNull(SyncClient(pairing.copy(token = "x".repeat(43))).findHost(), "wrong token")
        assertNull(SyncClient(pairing.copy(fingerprint = "0".repeat(64))).findHost(), "certificate of another computer")
    }

    @Test
    fun identitySurvivesARestart() {
        val again = ReceiverIdentity(computer.root)
        assertEquals(identity.fingerprint, again.fingerprint)
        assertEquals(identity.token, again.token)
    }
}
