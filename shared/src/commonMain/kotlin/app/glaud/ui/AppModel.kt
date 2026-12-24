package app.glaud.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.glaud.Glaud
import app.glaud.ai.Answer
import app.glaud.ai.ModelPackage
import app.glaud.ai.OwnServers
import app.glaud.ai.PassageSearch
import app.glaud.ai.buildQuestionPrompt
import app.glaud.store.ChatApp
import app.glaud.store.OwnServer
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
import app.glaud.sync.Pairing
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class Tab(val label: String) { Recordings("Recordings"), Ask("Ask"), Settings("Settings") }

/** What the screens need from the operating system. */
interface Platform {
    val isPhone: Boolean

    /** Asks for permission if needed, then records in the background. */
    fun startRecording(kind: RecordingKind)
    fun importAudio()

    /** Copies the text and opens the chosen chat app, ready to paste. */
    fun openChat(text: String, app: ChatApp)
    fun saveOrShareFile(name: String, text: String)

    /** Hands over [text] as a single file, ready to drop into a chat app. */
    fun shareForChat(name: String, text: String, app: ChatApp)

    /** Hands the recording itself and [prompt] to a chat app, for when there is no transcript. */
    fun openChatWithAudio(name: String, audio: File, prompt: String, app: ChatApp)

    /** Adds to a recording that was interrupted, or stopped by accident. */
    fun continueRecording(id: String)

    /** Phone only. */
    fun scanPairingCode() = Unit
    fun allowBackgroundUse() = Unit
    val backgroundUseAllowed: Boolean get() = true

    /** Computers only: null while receiving is off. Rows of dark squares, for drawing as a QR code. */
    fun pairing(): Pairing? = null
    fun qrCode(text: String): List<BooleanArray> = emptyList()
    val canRecordComputerAudio: Boolean get() = false

    /** Computers only: copies the relay script and opens the page to paste it into. */
    fun copyRelayScript() = Unit

    /** Computers only: uses the relay at the [address] Google gave it, if that works. */
    fun useRelay(address: String) = Unit

    /** Why the relay does not work at the moment, or null if it does or is off. */
    val relayProblem: String? get() = null

    fun copy(text: String)
}

/** Screen state. Everything that must survive a restart lives in the library instead. */
class AppModel(val glaud: Glaud, val platform: Platform) {
    var tab by mutableStateOf(Tab.Recordings)
    var openRecording by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)

    var question by mutableStateOf("")
    var answer by mutableStateOf<Answer?>(null)
        private set
    var partialAnswer by mutableStateOf<String?>(null)
        private set

    /** How far converting audio for a chat app is. Null while there is nothing to convert. */
    var preparing by mutableStateOf<Float?>(null)

    /** Models on the user's own servers to choose from. Null while not choosing. */
    var serverModels by mutableStateOf<List<OwnServer>?>(null)

    private val downloads = HashMap<String, Job>()

    fun open(id: String) {
        tab = Tab.Recordings
        openRecording = id
    }

    /** Offered for the rest of the day, so that it does not get in the way on old recordings. */
    fun canContinue(recording: Recording) = !glaud.recorder.isRecording.value &&
        System.currentTimeMillis() - recording.createdAtMs - (recording.durationMs ?: 0) < 12 * 3_600_000L

    /** Returns false when there is nowhere to go back to. */
    fun back(): Boolean = when {
        openRecording != null -> true.also { openRecording = null }
        tab != Tab.Recordings -> true.also { tab = Tab.Recordings }
        else -> false
    }

    fun download(model: ModelPackage) {
        downloads[model.id] = glaud.scope.launch { glaud.models.download(model) }
    }

    fun stopDownload(model: ModelPackage) {
        downloads.remove(model.id)?.cancel()
    }

    /** Looks on this computer, or at [address] if there is one. */
    fun findServerModels(address: String? = null, key: String = "") {
        glaud.scope.launch(Dispatchers.IO) {
            try {
                val found = if (address == null) OwnServers.onThisComputer() else OwnServers.modelsAt(address, key.trim())
                serverModels = found.ifEmpty { null }
                if (found.isEmpty()) message = "No model server is running there. In LM Studio, start the server on the Developer page."
            } catch (e: IOException) {
                message = e.message
            }
        }
    }

    fun useServerModel(server: OwnServer?) {
        glaud.library.updateSettings { it.copy(ownServer = server) }
        serverModels = null
    }

    fun ask() {
        val text = question.trim()
        if (text.isEmpty() || partialAnswer != null) return
        answer = null
        partialAnswer = ""
        glaud.scope.launch {
            try {
                answer = glaud.processor.answer(text) { partialAnswer = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                message = e.message ?: "That did not work"
            } finally {
                partialAnswer = null
            }
        }
    }

    fun askInChat() {
        val text = question.trim().ifEmpty { return }
        glaud.scope.launch {
            val passages = PassageSearch.over(glaud.library).find(text, limit = 20)
            if (passages.isEmpty()) message = "Nothing in your transcripts matches that question."
            else openChat(buildQuestionPrompt(text, passages))
        }
    }

    fun sendAudioToChat(id: String) {
        if (preparing != null) return
        val recording = glaud.library.get(id) ?: return
        platform.openChatWithAudio(recording.title, glaud.library.audioFile(id), glaud.audioPrompt(id) ?: return, glaud.library.settings.value.chatApp)
    }

    fun sendFileToChat(id: String) {
        val title = glaud.library.get(id)?.title ?: return
        platform.shareForChat(title, glaud.exportPrompt(id) ?: return, glaud.library.settings.value.chatApp)
    }

    fun sendToChat(id: String) {
        openChat(glaud.exportPrompt(id) ?: return)
    }

    private fun openChat(text: String) {
        val app = glaud.library.settings.value.chatApp
        platform.openChat(text, app)
        message = "Copied. Paste it into ${app.label}."
    }

    fun pair(link: String) {
        val pairing = Pairing.parse(link)
        if (pairing == null) {
            message = "That is not a Glaud pairing code"
        } else {
            glaud.library.updateSettings { it.copy(computer = pairing) }
            message = "Paired with ${pairing.name}. New recordings will be processed there."
        }
    }
}
