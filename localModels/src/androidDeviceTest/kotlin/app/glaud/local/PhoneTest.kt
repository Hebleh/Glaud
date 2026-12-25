package app.glaud.local

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.glaud.work.Answer
import app.glaud.work.Device
import app.glaud.work.LocalModels
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Installs as an app of its own, so running this never touches Glaud or its recordings. */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val device = Device(isPhone = true, threads = 4, memoryBytes = 0, File(context.applicationInfo.nativeLibraryDir))

    @Test
    fun theAppFindsThem() {
        assertTrue(LocalModels.find(context.filesDir, device, CoroutineScope(Dispatchers.Default)) is OnDeviceModels)
    }

    /** Android's regular expressions are stricter than desktop Java's. */
    @Test
    fun convertsFormulas() = assertEquals(
        "C₆H₁₂O₆ → ΔG < 0, 10⁶, a/b",
        plainFormulas("\$\\text{C}_6\\text{H}_{12}\\text{O}_6\$ \$\\rightarrow\$ \$\\Delta G < 0\$, \\(10^{6}\\), \$\\frac{a}{b}\$"),
    )

    /** Needs `-e model /data/local/tmp/some.gguf`. Also reports the speed, which only a real phone can tell. */
    @Test
    fun runsAModel() = runBlocking {
        val file = InstrumentationRegistry.getArguments().getString("model")?.let(::File)
        assumeTrue("no model given", file != null)
        val started = System.nanoTime()
        LlamaServer.packaged(device).open(file!!, LocalModel.phone, contextTokens = 4_096).use { model ->
            val loaded = System.nanoTime()
            val answer = model.generate("What is the capital of France? Answer in one sentence.", 60)
            Log.i("GlaudTest", "loaded in ${(loaded - started) / 1_000_000} ms, answered in ${(System.nanoTime() - loaded) / 1_000_000} ms: $answer")
            assertTrue(answer.isNotBlank())
        }
    }
}
