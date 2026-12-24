package app.glaud.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.glaud.Answer
import app.glaud.Glaud
import app.glaud.prompt.PassageSearch
import app.glaud.prompt.buildQuestionPrompt
import app.glaud.store.ChatApp
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
import app.glaud.sync.Pairing
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Tab(val label: String) { Recordings("Recordings"), Ask("Ask"), Settings("Settings") }

/** Something in the phone's settings that could cut a recording short, and a button that leads to it. */
class Obstacle(val text: String, val button: String, val remove: () -> Unit)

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
    val obstacles: List<Obstacle> get() = emptyList()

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

    fun open(id: String) {
        tab = Tab.Recordings
        openRecording = id
    }

    /** Runs a change that a button asked for. On a full storage it can fail, which must not close the app. */
    fun change(block: () -> Unit) = try {
        block()
    } catch (e: IOException) {
        message = "Could not save that: ${e.message}"
    }

    /** Offered for the rest of the day, so that it does not get in the way on old recordings. */
    fun canContinue(recording: Recording) = !glaud.recorder.isRecording.value && !recording.received &&
        System.currentTimeMillis() - recording.createdAtMs - (recording.durationMs ?: 0) < 12 * 3_600_000L

    /** Returns false when there is nowhere to go back to. */
    fun back(): Boolean = when {
        openRecording != null -> true.also { openRecording = null }
        tab != Tab.Recordings -> true.also { tab = Tab.Recordings }
        else -> false
    }

    /** Moves a recording to the bin. Windows refuses for a moment if it was just being played. */
    fun delete(id: String) {
        if (isRunning(id)) return
        openRecording = null
        glaud.player.stop()
        glaud.processor.cancel(id)
        glaud.scope.launch(Dispatchers.IO) {
            for (attempt in 1..10) {
                try {
                    return@launch glaud.library.delete(id)
                } catch (e: IOException) {
                    if (attempt == 10) message = "Could not delete it: ${e.message}"
                }
                delay(300)
            }
        }
    }

    /** True for the recording that is being made right now. */
    fun isRunning(id: String) = glaud.recorder.live.value?.id == id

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
