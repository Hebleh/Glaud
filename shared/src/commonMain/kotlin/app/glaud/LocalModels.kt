package app.glaud

import androidx.compose.runtime.Composable
import app.glaud.prompt.Passage
import app.glaud.store.Recording
import app.glaud.ui.AppModel
import java.io.File
import java.util.ServiceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What Glaud is running on. */
class Device(
    val isPhone: Boolean,
    /** Processor cores for work that someone is waiting for. */
    private val threads: Int,
    val memoryBytes: Long,
    /** The folder with the programs that are packaged with the app. */
    val programs: File,
    val capacity: StateFlow<Capacity> = MutableStateFlow(Capacity()),
) {
    /** Processor cores to use for heavy work that starts now. */
    fun threads(fast: Boolean = capacity.value.inFront) = if (fast) threads else minOf(threads, FEW_THREADS)

    private companion object {
        const val FEW_THREADS = 2
    }
}

/**
 * Summaries and answers written on this device, or on a server of the user's own. They are an extra: Glaud records,
 * transcribes and shares without them, only calls them when nothing else needs doing, and carries on when they fail.
 *
 * The code is in the `localModels` module. The base app never mentions it, and can be built without it.
 */
interface LocalModels {
    /** Whether there is a model to use right now. */
    val ready: StateFlow<Boolean>

    /** Writes a summary in Markdown. Cancelled when a recording or a transcript needs the device, and asked again later. */
    suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit): String

    /** Answers from [sources], citing them as [1], [2] and so on. [onText] gets the answer so far. */
    suspend fun answer(question: String, sources: List<Passage>, onText: (String) -> Unit): String

    /** Their part of the settings screen. */
    @Composable
    fun Settings(model: AppModel)

    /** Whoever offers local models lists one of these in `META-INF/services`. */
    interface Provider {
        /** @param root the folder where Glaud keeps its files */
        fun create(root: File, device: Device, scope: CoroutineScope): LocalModels
    }

    companion object {
        /** Null if the app was built without them, or if they do not start. */
        fun find(root: File, device: Device, scope: CoroutineScope): LocalModels? = try {
            ServiceLoader.load(Provider::class.java, LocalModels::class.java.classLoader).firstOrNull()?.create(root, device, scope)
        } catch (e: Throwable) { // includes the errors for missing and broken classes
            System.err.println("Glaud runs without local models: $e")
            null
        }
    }
}
