package app.glaud

import app.glaud.audio.PcmSink
import app.glaud.audio.SilentSource
import app.glaud.calendar.Moment
import app.glaud.data.Folder
import app.glaud.data.Pairing
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import app.glaud.store.Library
import app.glaud.work.Device
import app.glaud.work.Finished
import app.glaud.work.Step
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Whatever else is broken, a recording is made and kept. Add anything new that can fail. */
class GlaudTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val away = Pairing("Away", listOf("127.0.0.1"), 1, "0".repeat(64), "x".repeat(32))

    @AfterTest
    fun cleanUp() {
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    @Test
    fun recordingSurvivesBrokenExtras(): Unit = runBlocking {
        var app: Glaud? = null
        try {
            val old = "20260101-090000-abcd"
            val oldDir = File(root, "recordings/$old").apply { mkdirs() }
            oldDir.resolve("recording.json").writeText("""{"id":"$old","title":"Old","kind":"Class","createdAtMs":1,"durationMs":1000}""")
            oldDir.resolve("audio.opus").writeText("damaged")
            oldDir.resolve("transcript.json").writeText("{ damaged")
            File(root, "settings.json").mkdirs()
            File(root, "voices.json").mkdirs()
            File(root, "folders.json").mkdirs()
            app = Glaud(root, Device(false, 2, 0, root), scope) { NoSpeaker }
            val glaud = app!!
            assertEquals("Old", glaud.library.get(old)?.title)
            assertTrue(glaud.library.voices.all.value.isEmpty())
            File(root, "settings.json").deleteRecursively()
            File(root, "voices.json").deleteRecursively()
            glaud.library.updateSettings { it.copy(computer = away, transcribeAutomatically = false) }
            glaud.onRecorded = { error("a notification that fails") }
            glaud.processor.enqueue(old, Step.Transcribe) // without a speech model, and from a damaged file
            scope.launch { glaud.sync { error("no network") } }
            glaud.saveFolder(Folder("Biology"))
            glaud.recorder.start(RecordingKind.Class, glaud.library.folders.find("Biology")) { SilentSource() }
            val id = glaud.recorder.live.value!!.id
            assertEquals("Biology", glaud.library.get(id)?.title)
            withTimeout(30_000) { glaud.recorder.live.first { (it?.elapsedMs ?: 0) >= 1_200 } }
            glaud.recorder.mark()
            glaud.recorder.stop()
            withTimeout(30_000) { glaud.recorder.isRecording.first { !it } }
            val recording = assertNotNull(glaud.library.get(id))
            assertTrue(recording.durationMs!! >= 1_200)
            assertEquals(1, recording.marks.size)
            withTimeout(30_000) { glaud.library.items.first { all -> all.single { it.recording.id == id }.recording.sendToComputer } }
            assertTrue(glaud.library.items.value.any { it.recording.id == id && it.recording.durationMs != null })
            assertEquals("Old", glaud.library.get(old)?.title)
            glaud.processor.enqueue(id, Step.Transcribe)
            withTimeout(30_000) { glaud.processor.jobs.first { it.isEmpty() } }
            assertNotNull(glaud.library.get(id)?.error)
            glaud.library.saveTranscript(id, Transcript(listOf(Segment(0, 1_000, "Hello"))))
            glaud.processor.enqueue(id, Step.Summarize)
            withTimeout(30_000) { glaud.processor.jobs.first { it.isEmpty() } }
            assertNotNull(glaud.library.get(id)?.summaryError)
            assertFalse(withTimeout(30_000) { glaud.sync { null } })
            assertNotNull(glaud.library.get(id)?.durationMs)
        } finally {
            app?.recorder?.stop()
            app?.player?.stop()
        }
    }

    /** Glaud died before anything was saved, and nobody went on with that recording. */
    @Test
    fun aRecordingWithoutSoundWaitsForNothing() {
        val id = Library(root).run {
            updateSettings { it.copy(computer = away) }
            create(RecordingKind.Class).id.also(::setActive)
        }
        val glaud = Glaud(root, Device(false, 2, 0, root), scope) { NoSpeaker }
        assertEquals(id, glaud.endInterrupted()?.id)
        assertNull(glaud.library.interrupted)
        assertFalse(glaud.library.get(id)!!.sendToComputer)
    }

    @Test
    fun asksAboutAMeetingUntilItIsAnswered() {
        val glaud = Glaud(root, Device(false, 2, 0, root), scope) { NoSpeaker }
        val library = glaud.library
        glaud.saveFolder(Folder("Biology 101", group = "3"))
        fun addTalk(change: (Recording) -> Recording = { it }, vararg said: String): String {
            val id = library.create(RecordingKind.Class, folder = library.folders.find("Biology 101")).id
            library.update(id) { change(it.copy(durationMs = 60_000)) }
            library.finishTranscript(id, Transcript(said.mapIndexed { i, text -> Segment(i * 5_000L, i * 5_000L + 4_000, text, i % 2) }, listOf(Speaker(0), Speaker(1))))
            return id
        }
        val talk = arrayOf("We should meet again.", "How about tomorrow at 3?", "Works for me.")
        val id = addTalk(said = talk)
        val meeting = glaud.meetingsIn(id).single()
        assertEquals(Moment(LocalDate.now().plusDays(1), LocalTime.of(15, 0)), Moment(meeting.day, meeting.time))
        assertTrue(meeting.agreed)
        assertContains(Finished(library.get(id)!!, Step.Transcribe, meeting).message, "Add that to your calendar?")
        glaud.answerMeeting(id, meeting)
        assertEquals(emptyList(), glaud.meetingsIn(id))
        assertEquals(emptyList(), Glaud(root, Device(false, 2, 0, root), scope) { NoSpeaker }.meetingsIn(id), "not after a restart either")

        assertEquals(1, glaud.meetingsIn(addTalk(said = talk)).size)
        assertEquals(emptyList(), glaud.meetingsIn(addTalk({ it.copy(imported = true) }, *talk)), "nobody knows when that was")
        assertEquals(emptyList(), glaud.meetingsIn(addTalk({ it.copy(received = true) }, *talk)), "the phone asks")
        assertEquals(emptyList(), glaud.meetingsIn(addTalk({ it.copy(createdAtMs = it.createdAtMs - 3 * 86_400_000L) }, *talk)), "that is over")
    }

    private object NoSpeaker : PcmSink {
        override fun write(samples: ShortArray) = Unit
        override fun close() = Unit
    }
}
