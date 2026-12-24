package app.glaud

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.glaud.ai.LiteRtModel
import app.glaud.ai.ModelCatalog
import app.glaud.ai.Step
import app.glaud.store.RecordingKind
import app.glaud.sync.Pairing
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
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
        glaud.library.updateSettings { it.copy(defaultKind = RecordingKind.Class, transcribeAutomatically = false) }
        glaud.import("Test clip") { importAudio(context, Uri.fromFile(clip), it) }
        return glaud.library.items.value.map { it.recording.id }.first { it !in before }
    }

    private fun report(text: String) = Log.i("GlaudTest", text)

    @Test
    fun transcribesOnThePhone() = runBlocking {
        assumeTrue("no speech model", glaud.models.isReady(ModelCatalog.speech.id))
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

    @Test
    fun runsTheLanguageModel() = runBlocking {
        val model = ModelCatalog.languageModels.firstOrNull { glaud.models.isReady(it.id) }
        assumeTrue("no language model", model != null)
        val started = System.nanoTime()
        LiteRtModel.open(glaud.models.file(model!!), contextTokens = 1_024, cpuThreads = 4).use {
            val answer = it.generate("What is the capital of France? Answer with one word.", 16)
            report("answered in ${(System.nanoTime() - started) / 1_000_000} ms: $answer")
            assertTrue(answer, "Paris" in answer)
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
