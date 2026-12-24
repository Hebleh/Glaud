package app.glaud

import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.glaud.ai.Passage
import app.glaud.ai.PassageSearch
import app.glaud.ai.plainFormulas
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.store.RecordingKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android's regular expressions are stricter than desktop Java's, so text handling needs checking on a device too. */
@RunWith(AndroidJUnit4::class)
class ScreenTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val library = context.glaud.library

    private fun textOnScreen(): String {
        val out = StringBuilder()
        fun visit(node: AccessibilityNodeInfo?) {
            node ?: return
            node.text?.let { out.append(it).append('\n') }
            for (i in 0 until node.childCount) visit(node.getChild(i))
        }
        visit(instrumentation.uiAutomation.rootInActiveWindow)
        return out.toString()
    }

    @Test
    fun convertsFormulasAndFindsMisheardWords() {
        assertEquals("C₆H₁₂O₆ → ΔG < 0, 10⁶, a/b", plainFormulas("\$\\text{C}_6\\text{H}_{12}\\text{O}_6\$ \$\\rightarrow\$ \$\\Delta G < 0\$, \\(10^{6}\\), \$\\frac{a}{b}\$"))
        val recording = library.create(RecordingKind.Class)
        try {
            val found = PassageSearch(listOf(Passage(recording, 0, "An exagonic reaction is favorable."))).find("exergonic?")
            assertEquals(1, found.size)
        } finally {
            library.delete(recording.id)
        }
    }

    @Test
    fun showsASummary() {
        val id = library.create(RecordingKind.Class, title = "Screen test").id
        try {
            OggOpusWriter(library.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * 2)) }
            library.update(id) { it.copy(durationMs = 2_000) }
            library.saveTranscript(id, Transcript(listOf(Segment(0, 1_000, "Hello"))))
            library.saveSummary(id, "## Overview:\n**Enzymes** speed up *reactions* with `ATP`.\n- [ ] Read chapter 7\n1. First question")
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.OPEN, id))
            var seen = ""
            for (attempt in 1..20) {
                Thread.sleep(500)
                seen = textOnScreen()
                if ("Read chapter 7" in seen) break
            }
            for (expected in listOf("Screen test", "Overview\n", "Enzymes speed up reactions with ATP.", "☐", "Read chapter 7", "First question")) {
                assertTrue("'$expected' is missing from:\n$seen", expected in seen)
            }
        } finally {
            library.delete(id)
        }
    }
}
