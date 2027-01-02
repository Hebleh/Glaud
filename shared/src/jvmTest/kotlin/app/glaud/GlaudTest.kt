package app.glaud

import app.glaud.audio.OggOpusWriter
import app.glaud.audio.PcmSink
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.SilentSource
import app.glaud.data.Folder
import app.glaud.data.Gap
import app.glaud.data.Mark
import app.glaud.data.Pairing
import app.glaud.data.RecordingKind
import app.glaud.data.Segment
import app.glaud.data.Transcript
import app.glaud.store.Library
import app.glaud.work.Device
import app.glaud.work.Step
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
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

    /** The phone gave up, the tablet went on, and its sound arrives as a file. The computer is away, and there is no speech model. */
    @Test
    fun aRecordingGoesOnFromAnotherDevice() {
        val nine = Instant.parse("2026-09-01T09:00:00Z")
        fun Library.record(at: Instant, seconds: Int): String = create(RecordingKind.Class, at).id.also { id ->
            OggOpusWriter(audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * seconds)) }
            update(id) { it.copy(durationMs = seconds * 1_000L) }
        }
        val tablet = Library(File(root, "tablet"))
        val there = tablet.record(nine.plusSeconds(60), seconds = 5)
        val glaud = Glaud(File(root, "phone"), Device(false, 2, 0, root), scope) { NoSpeaker }
        val here = glaud.library.get(glaud.library.record(nine, seconds = 7))!!
        glaud.library.updateSettings { it.copy(computer = away) }
        glaud.import("$there (1)") { target -> assertTrue(OggOpusWriter.import(tablet.audioFile(there)::inputStream, target)) }
        val arrived = glaud.library.items.value.first().recording
        assertEquals(nine.plusSeconds(60) to false, arrived.createdAt to arrived.imported, "its name says when it was made")
        assertTrue(arrived.isUnnamed)

        // The end of the first one never got to the disk.
        val both = glaud.combine(here.copy(durationMs = 20_000), arrived, missed = "The exam")
        assertEquals(listOf(Gap(7_000, 53_000)) to listOf(Mark(7_000, "The exam")), both.gaps to both.notes)
        assertTrue(glaud.library.get(both.id)!!.sendToComputer, "one transcript for everything")
        assertEquals(here, glaud.library.get(here.id))
    }

    private object NoSpeaker : PcmSink {
        override fun write(samples: ShortArray) = Unit
        override fun close() = Unit
    }
}
