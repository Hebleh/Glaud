package app.glaud.local

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.glaud.data.Recording
import app.glaud.data.Transcript
import app.glaud.prompt.Passage
import app.glaud.prompt.buildQuestionPrompt
import app.glaud.prompt.transcriptLines
import app.glaud.store.Library
import app.glaud.store.ModelDownload
import app.glaud.store.ModelPackage
import app.glaud.store.ModelState
import app.glaud.store.StoredValue
import app.glaud.work.Device
import app.glaud.work.LocalModels
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.nullable

/** How the base app finds this module. It is listed in `META-INF/services`. */
class OnDeviceModelsProvider : LocalModels.Provider {
    override fun create(root: File, device: Device, scope: CoroutineScope): LocalModels = OnDeviceModels(root, device, scope)
}

/** The one model for this kind of device, and a bigger one on a server of the user's own if they have chosen one. */
class OnDeviceModels(root: File, private val device: Device, private val scope: CoroutineScope) : LocalModels {
    private val model = LocalModel.choose(device.isPhone, device.memoryBytes, LlamaServer.probeHardware(device))
    internal val download = ModelDownload(
        File(root, "models"), ModelPackage(model.name, "Writes summaries and answers questions offline.", listOf(model.file)), scope,
    )
    private val storedServer = StoredValue(File(root, "own-server.json"), OwnServer.serializer().nullable, null)

    /** Does the work instead of the model on this device whenever it can be reached. */
    internal val server: StateFlow<OwnServer?> get() = storedServer.value

    /** Models on the user's own servers to choose from. Null while not choosing. */
    internal var offered by mutableStateOf<List<OwnServer>?>(null)

    override val ready: StateFlow<Boolean> = combine(download.state, server) { state, server -> state == ModelState.Ready || server != null }
        .stateIn(scope, SharingStarted.Eagerly, download.isReady || server.value != null)

    init {
        deleteReplaced()
    }

    /** Frees the space of models that an earlier version used. */
    private fun deleteReplaced() {
        val wanted = listOf(File(download.dir, model.file.path), File(download.dir, "${model.file.path}.part"))
        for (folder in FOLDERS) File(download.dir, folder).listFiles()?.filter { it !in wanted }?.forEach { it.delete() }
    }

    /** Looks on this computer, or at [address] if there is one. */
    internal fun findServers(address: String?, key: String, onProblem: (String) -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                val found = if (address == null) OwnServers.onThisComputer() else OwnServers.modelsAt(address, key.trim())
                offered = found.ifEmpty { null }
                if (found.isEmpty()) onProblem("No model server is running there. In LM Studio, start the server on the Developer page.")
            } catch (e: IOException) {
                onProblem(e.message ?: "That did not work")
            }
        }
    }

    /** Null goes back to the model on this device. */
    internal fun use(server: OwnServer?) {
        storedServer.update { server }
        offered = null
    }

    override suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit): String =
        open(Summarizer.estimateTokens(transcriptLines(transcript, recording).joinToString("\n")), Summarizer.ANSWER_TOKENS).use { Summarizer(it).summarize(recording, transcript, onProgress) }

    override suspend fun answer(question: String, sources: List<Passage>, onText: (String) -> Unit): String {
        val prompt = buildQuestionPrompt(question, sources)
        return open(Summarizer.estimateTokens(prompt), ANSWER_TOKENS).use { model ->
            plainFormulas(model.generate(prompt, ANSWER_TOKENS, onText = { onText(plainFormulas(it)) }))
        }
    }

    /** A model that can read [textTokens] and write [answerTokens]. If that is too much for it, it has less room than asked for. */
    private suspend fun open(textTokens: Int, answerTokens: Int): LanguageModel {
        server.value?.let { own ->
            try {
                return withContext(Dispatchers.IO) { OwnServers.open(own) }
            } catch (e: IOException) {
                if (!download.isReady) throw e
            }
        }
        check(download.isReady) { "Download the summary model in Settings first, or send this to a chat app" }
        val contextTokens = model.contextFor(textTokens + Summarizer.PROMPT_TOKENS + answerTokens)
        return LlamaServer.packaged(device).open(File(download.dir, model.file.path), model, contextTokens)
    }

    @Composable
    override fun Settings(library: Library, onMessage: (String) -> Unit) = LocalModelSettings(this, library, device.isPhone, onMessage)

    private companion object {
        const val ANSWER_TOKENS = 600

        /** Where this and earlier versions keep their models. The first one is from before the current pair. */
        val FOLDERS = listOf("gemma", "summary")
    }
}
