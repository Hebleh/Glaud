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

/** One model on this device, and a bigger one on a server of the user's own if they have chosen one. */
class OnDeviceModels(root: File, private val device: Device, private val scope: CoroutineScope) : LocalModels {
    private val folder = File(root, "models")
    private val downloads = LocalModel.all.associateWith { model ->
        ModelDownload(folder, ModelPackage(model.name, "Writes summaries and answers questions offline.", listOf(model.file)), scope)
    }

    /** Whatever is on this device is used, even if another model would be chosen for it today. */
    private val present: LocalModel? get() = downloads.entries.firstOrNull { it.value.isReady }?.key
    private val storedServer = StoredValue(File(root, "own-server.json"), OwnServer.serializer().nullable, null)

    /** Does the work instead of the model on this device whenever it can be reached. */
    internal val server: StateFlow<OwnServer?> get() = storedServer.value

    /** Models on the user's own servers to choose from. Null while not choosing. */
    internal var offered by mutableStateOf<List<OwnServer>?>(null)

    override val ready: StateFlow<Boolean> = combine(server, combine(downloads.values.map { it.state }) { ModelState.Ready in it }) { server, isPresent -> isPresent || server != null }
        .stateIn(scope, SharingStarted.Eagerly, present != null || server.value != null)

    init {
        deleteReplaced()
    }

    /** Frees the space of models that an earlier version used. */
    private fun deleteReplaced() {
        val wanted = LocalModel.all.flatMap { listOf(File(folder, it.file.path), partOf(it)) }
        for (name in FOLDERS) File(folder, name).listFiles()?.filter { it !in wanted }?.forEach { it.delete() }
    }

    private fun partOf(model: LocalModel) = File(folder, "${model.file.path}.part")

    /** The model that is here or half here. Null if that is still to be decided. */
    internal fun begun(): ModelDownload? = (present ?: LocalModel.all.firstOrNull { partOf(it).exists() })?.let(downloads::getValue)

    /** The best model for this device. Takes seconds the first time, so it must not hold anything up. */
    internal suspend fun best(): ModelDownload = withContext(Dispatchers.IO) {
        downloads.getValue(LocalModel.choose(device.isPhone, device.memoryBytes, LlamaServer.probeHardware(device)))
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
        open((transcriptLines(transcript, recording) + recording.terms.joinToString()).joinToString("\n"), Summarizer.ANSWER_TOKENS).use { Summarizer(it).summarize(recording, transcript, onProgress) }

    override suspend fun answer(question: String, sources: List<Passage>, onText: (String) -> Unit): String {
        val prompt = buildQuestionPrompt(question, sources)
        return open(prompt, ANSWER_TOKENS).use { model ->
            plainFormulas(model.generate(prompt, ANSWER_TOKENS, onText = { onText(plainFormulas(it)) }))
        }
    }

    /** A model that can read [text] and write [answerTokens]. If that is too much for it, it has less room than asked for. */
    private suspend fun open(text: String, answerTokens: Int): LanguageModel {
        server.value?.let { own ->
            try {
                return withContext(Dispatchers.IO) { OwnServers.open(own) }
            } catch (e: IOException) {
                if (present == null) throw e
            }
        }
        val model = checkNotNull(present) { "Download the summary model in Settings first, or send this to a chat app" }
        val contextTokens = model.contextFor(Summarizer.mostTokens(text) + Summarizer.PROMPT_TOKENS + answerTokens)
        return LlamaServer.packaged(device).open(File(folder, model.file.path), model, contextTokens)
    }

    @Composable
    override fun Settings(library: Library, onMessage: (String) -> Unit) = LocalModelSettings(this, library, device.isPhone, onMessage)

    private companion object {
        const val ANSWER_TOKENS = 600

        /** Where this and earlier versions keep their models. The first one is from before the current pair. */
        val FOLDERS = listOf("gemma", "summary")
    }
}
