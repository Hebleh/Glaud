package app.glaud

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.glaud.audio.OggOpusReader
import app.glaud.audio.PcmSource
import app.glaud.audio.SAMPLE_RATE
import app.glaud.data.Pairing
import app.glaud.data.RecordingKind
import app.glaud.data.Segment
import app.glaud.data.Transcript
import app.glaud.store.Library
import app.glaud.sync.Relay
import app.glaud.sync.RelayFiles
import app.glaud.sync.RemoteResult
import app.glaud.sync.ScriptMailbox
import app.glaud.sync.SealedMailbox
import app.glaud.sync.Sender
import app.glaud.work.Step
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real models and a real computer. Each test is skipped until its files are on the device (see docs/DEVELOPING.md). */
@RunWith(AndroidJUnit4::class)
class RealPhoneTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val glaud = context.glaud
    private val clip = File(context.filesDir, "test/clip.m4a")

    private fun importClip(): String {
        assumeTrue("no test clip", clip.exists())
        val before = glaud.library.items.value.map { it.recording.id }.toSet()
        glaud.library.updateSettings { it.copy(defaultKind = RecordingKind.Class) }
        glaud.import("Test clip") { importAudio(context, Uri.fromFile(clip), it) }
        return glaud.library.items.value.map { it.recording.id }.first { it !in before }
    }

    private fun report(text: String) = Log.i("GlaudTest", text)

    @Test
    fun transcribesOnThePhone() = runBlocking {
        assumeTrue("no speech model", glaud.speechModel.isReady)
        glaud.library.updateSettings { it.copy(computer = null) }
        val id = importClip()
        val started = System.nanoTime()
        glaud.processor.enqueue(id, Step.Transcribe)
        withTimeout(300_000) { glaud.processor.jobs.first { it.isEmpty() } }
        assertEquals(null, glaud.library.get(id)?.error)
        val text = glaud.library.transcript(id)!!.toText()
        report("transcribed ${glaud.library.get(id)?.durationMs} ms in ${(System.nanoTime() - started) / 1_000_000} ms: $text")
        assertTrue(text, text.contains("Calvin cycle", ignoreCase = true))
    }

    /** A class begins while a summary is being written. The sound is made up, so this needs no microphone. */
    @Test
    fun aSummaryMakesRoomForARecording() {
        assumeTrue("no model for summaries", glaud.localModels?.ready?.value == true)
        /** Also finds what an engine leaves behind when it ends badly. */
        fun engineRuns() = File("/proc").listFiles { file -> file.name.all(Char::isDigit) }.orEmpty().any { process ->
            runCatching { "llama-server" in File(process, "cmdline").readText() }.getOrDefault(false)
        }
        fun waitFor(what: String, seconds: Int, condition: () -> Boolean): Long {
            val started = SystemClock.elapsedRealtime()
            while (!condition()) {
                assertTrue("$what took longer than $seconds s", SystemClock.elapsedRealtime() - started < seconds * 1_000)
                Thread.sleep(20)
            }
            return SystemClock.elapsedRealtime() - started
        }
        val silence = object : PcmSource {
            override fun read(buffer: ShortArray) = minOf(buffer.size, SAMPLE_RATE / 50).also { Thread.sleep(20); buffer.fill(0) }
            override fun close() = Unit
        }
        val library = glaud.library
        val lecture = library.create(RecordingKind.Class).id
        val said = List(400) { Segment(it * 7_000L, it * 7_000L + 6_000, "Step $it of the Calvin cycle turns carbon dioxide into sugar with the energy of light.") }
        library.saveTranscript(lecture, Transcript(said))
        library.update(lecture) { it.copy(durationMs = 2_800_000) }
        try {
            glaud.processor.enqueue(lecture, Step.Summarize)
            waitFor("starting the engine", 60) { engineRuns() }
            Thread.sleep(15_000) // it has read the model and is at work
            assertTrue("The engine is gone: ${library.get(lecture)?.summaryError}", engineRuns())
            glaud.recorder.start(RecordingKind.Class) { silence }
            report("the engine was gone ${waitFor("making room", 5) { !engineRuns() }} ms after a recording began")
            Thread.sleep(5_000)
            assertFalse("The engine came back during the recording", engineRuns())
            val id = glaud.recorder.live.value!!.id
            glaud.recorder.stop()
            val saved = OggOpusReader.durationMs(library.audioFile(id))
            library.discard(id)
            assertTrue("Only $saved ms were saved", saved > 4_500)
            report("the engine was back ${waitFor("going on", 60) { engineRuns() }} ms after the recording of $saved ms")
        } finally {
            glaud.recorder.stop()
            glaud.processor.cancel(lecture)
            library.discard(lecture)
        }
    }

    /** The phone's half of the relay, with this test playing the computer. */
    @Test
    fun usesTheRelay() = runBlocking {
        val address = InstrumentationRegistry.getArguments().getString("relay")
        assumeTrue("no relay given", address != null)
        val token = "test".repeat(10)
        val relay = SealedMailbox(ScriptMailbox(address!!, Relay.secretFor(token)), Relay.keyFor(token))
        val root = File(context.cacheDir, "relay-test").apply { deleteRecursively(); mkdirs() }
        try {
            val library = Library(root)
            val id = library.create(RecordingKind.Class).id
            val audio = Random.nextBytes(3_000_000)
            library.audioFile(id).writeBytes(audio)
            library.update(id) { it.copy(durationMs = 1_000, sendToComputer = true) }
            library.updateSettings { it.copy(computer = Pairing("PC", listOf("127.0.0.1"), port = 9, "a".repeat(64), token)) } // nobody answers there
            val sender = Sender(library, openRelay = { relay })
            assertFalse(sender.run())
            val names = RelayFiles(id, audio.size.toLong())
            assertArrayEquals(audio, relay.get(names.part(0))!! + relay.get(names.part(1))!!)
            val result = RemoteResult(done = true, Transcript(listOf(Segment(0, 1_000, "Hello"))), "A summary")
            relay.put(names.result, Library.JSON.encodeToString(RemoteResult.serializer(), result).encodeToByteArray())
            assertTrue(sender.run())
            assertEquals("A summary", library.summary(id))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sendsToTheComputerAndGetsNotesBack() = runBlocking {
        val pairing = InstrumentationRegistry.getArguments().getString("pairing")?.let(Pairing::parse)
        assumeTrue("no computer given", pairing != null)
        glaud.library.updateSettings { it.copy(computer = pairing, useMobileData = true) }
        try {
            val id = importClip() // sent by itself, because a computer is paired
            withTimeout(240_000) { glaud.library.items.first { items -> items.any { it.recording.id == id && !it.recording.sendToComputer } } }
            assertEquals(null, glaud.library.get(id)?.error)
            report("computer said: ${glaud.library.transcript(id)?.toText()}\n${glaud.library.summary(id)}")
            assertTrue(glaud.library.transcript(id)!!.toText().contains("Calvin cycle", ignoreCase = true))
        } finally {
            glaud.library.updateSettings { it.copy(computer = null) }
        }
    }
}
