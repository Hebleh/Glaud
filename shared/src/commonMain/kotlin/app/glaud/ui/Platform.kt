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

