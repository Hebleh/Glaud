package app.glaud.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.glaud.data.Folder
import app.glaud.data.Pairing
import app.glaud.data.RecordingKind
import app.glaud.picture.PicturesForChat
import app.glaud.store.ChatApp
import java.io.File

/** Something in the phone's settings that could cut a recording short, and a button that leads to it. */
class Obstacle(val text: String, val button: String, val remove: () -> Unit)

/** What the screens need from the operating system. */
interface Platform {
    val isPhone: Boolean

    /** Asks for permission if needed, then records in the background. */
    fun startRecording(kind: RecordingKind, folder: Folder? = null)

    /** What people choose goes into the folder that is open. */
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

    /** Phone only: hands over the sound of a recording under a name that tells Glaud on another device when it was made. */
    fun sendRecording(id: String, audio: File) = Unit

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
