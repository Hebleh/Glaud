package app.glaud.ui

import app.glaud.data.Transcript
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.glaud.work.Answer
import app.glaud.Glaud
import app.glaud.picture.NewPicture
import app.glaud.picture.PicturesForChat
import app.glaud.picture.nameOf
import app.glaud.prompt.PassageSearch
import app.glaud.prompt.buildQuestionPrompt
import app.glaud.prompt.pictureLabel
import app.glaud.prompt.transcriptLines
import app.glaud.store.ChatApp
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Pairing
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

    /** Lets people choose pictures for [AppModel.addPictures]. */
    fun choosePictures()

    /** Adds the pictures on the clipboard. Returns false if there are none. */
    fun pastePictures(): Boolean

    /** Opens [app] with [text]. Returns what is left to do there. */
    fun openChat(text: String, app: ChatApp): String

    /** False if [text] is too long for [app] that way, so that it has to be a file. */
    fun takesAsText(text: String, app: ChatApp) = true

    /** Lets people keep [text], with the [pictures] it mentions next to it under these names. */
    fun saveOrShareFile(name: String, text: String, pictures: Map<String, File>)

    /**
     * Hands over [text] as a file, together with the [pictures]. It depends on how they come along what [text] has to say
     * about them. Without an [app], this makes one single file for any app.
     */
    fun shareForChat(name: String, pictures: PicturesForChat, app: ChatApp?, text: (aboutPictures: String?) -> String)

    /** Hands the recording itself and [prompt] to a chat app, for when there is no transcript. */
    fun openChatWithAudio(name: String, audio: File, prompt: String, pictures: PicturesForChat?, app: ChatApp)

    /** False if [app] would keep the pictures and drop the sound. */
    fun takesPicturesWithAudio(app: ChatApp) = true

    /** Adds to a recording that was interrupted, or stopped by accident. */
    fun continueRecording(id: String)

    /** Phone only. */
    fun scanPairingCode() = Unit
    fun takePicture() = Unit
    val canPastePictures: Boolean get() = false

    /** Computers only: other ways to add a picture. */
    val pictureHint: String? get() = null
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

    /** The files that this makes are called like the recording. So this asks for its name first, if it has none yet. */
    fun onceNamed(id: String, action: () -> Unit) {
        if (glaud.library.get(id)?.isUnnamed == true) naming = Naming(id, action) else action()
    }

    /** A recording that needs a name, and what to do afterwards. */
    class Naming(val id: String, val action: () -> Unit)

    var naming by mutableStateOf<Naming?>(null)

    fun sendAudioToChat(id: String) = onceNamed(id) {
        val recording = glaud.library.get(id)
        if (recording != null && preparing == null) {
            val app = glaud.library.settings.value.chatApp
            val pictures = if (!platform.takesPicturesWithAudio(app)) null
            else PicturesForChat(glaud.library, recording, maxFiles = 5) // next to the instructions and up to four parts of audio
            if (pictures == null && recording.pictures.isNotEmpty()) message = "${app.label} takes either sound or pictures, so the pictures stay here. Once there is a transcript, it gets them along with that."
            platform.openChatWithAudio(recording.fileName, glaud.library.audioFile(id), glaud.audioPrompt(id, pictures?.about)!!, pictures, app)
        }
    }

    fun sendFileToChat(id: String) = onceNamed(id) { shareForChat(id, app = null) }

    fun sendToChat(id: String) {
        val app = glaud.library.settings.value.chatApp
        val text = glaud.exportPrompt(id) ?: return
        if (glaud.library.get(id)?.pictures.isNullOrEmpty() && platform.takesAsText(text, app)) openChat(text)
        else onceNamed(id) { shareForChat(id, app) }
    }

    private fun shareForChat(id: String, app: ChatApp?) {
        val recording = glaud.library.get(id) ?: return
        val pictures = PicturesForChat(glaud.library, recording, maxFiles = 9) // ten at once is the most that some apps take
        platform.shareForChat(recording.fileName, pictures, app) { about -> glaud.exportPrompt(id, about).orEmpty() }
    }

    /** The summary and the transcript as Markdown. The pictures become files next to it. */
    fun exportNotes(id: String) = onceNamed(id) {
        val recording = glaud.library.get(id)
        val transcript = glaud.library.transcript(id)
        if (recording != null && transcript != null) {
            val names = recording.pictures.map(recording::nameOf)
            fun linked(text: String, link: (label: String, name: String) -> String) = names.foldIndexed(text) { index, all, name ->
                val label = pictureLabel(index + 1)
                all.replace("($label)", link(label, name))
            }
            val summary = glaud.library.summary(id)?.let { linked(it) { label, name -> "([$label](<$name>))" } + "\n\n---\n\n" }.orEmpty()
            val text = linked(transcriptLines(transcript, recording).joinToString("\n\n")) { label, name -> "![$label](<$name>)" }
            val files = names.zip(recording.pictures) { name, picture -> name to glaud.library.pictureFile(id, picture.file) }.toMap()
            platform.saveOrShareFile(recording.fileName, "# ${recording.title}\n\n$summary## Transcript\n\n$text\n", files)
        }
    }

    /** Puts pictures where they belong, and says where that is. */
    fun addPictures(pictures: List<() -> NewPicture>) {
        if (pictures.isEmpty()) return
        val shown = openRecording.takeIf { tab == Tab.Recordings }
        glaud.scope.launch(Dispatchers.IO) {
            val result = glaud.pictures.add(pictures, shown)
            message = result.message
            val id = result.recordingId ?: return@launch
            glaud.tellComputer(id)
            if (!isRunning(id)) open(id)
        }
    }

    private fun openChat(text: String) {
        message = platform.openChat(text, glaud.library.settings.value.chatApp)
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
