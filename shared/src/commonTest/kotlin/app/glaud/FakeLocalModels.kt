package app.glaud

import app.glaud.data.Transcript
import androidx.compose.runtime.Composable
import app.glaud.prompt.Passage
import app.glaud.data.Recording
import app.glaud.ui.AppModel
import kotlinx.coroutines.flow.MutableStateFlow

/** Stands in for the localModels module. Overridden by tests in which it misbehaves. */
open class FakeLocalModels(ready: Boolean = true) : LocalModels {
    override val ready = MutableStateFlow(ready)

    override suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit): String {
        onProgress(0.5f)
        return "A summary"
    }

    override suspend fun answer(question: String, sources: List<Passage>, onText: (String) -> Unit) = "An answer [1]"

    @Composable
    override fun Settings(model: AppModel) = Unit
}
