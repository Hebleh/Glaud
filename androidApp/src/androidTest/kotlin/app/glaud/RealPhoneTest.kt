package app.glaud

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
