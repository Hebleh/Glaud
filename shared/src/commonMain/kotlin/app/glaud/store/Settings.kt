package app.glaud.store

import app.glaud.data.RecordingKind
import app.glaud.data.Pairing
import kotlinx.serialization.Serializable

enum class ChatApp(val label: String, val url: String) {
    Gemini("Gemini", "https://gemini.google.com/app"),
    ChatGpt("ChatGPT", "https://chatgpt.com/"),
    Claude("Claude", "https://claude.ai/new"),
}

@Serializable
data class Settings(
    val defaultKind: RecordingKind = RecordingKind.Class,
    val chatApp: ChatApp = ChatApp.Gemini,
    val transcribeAutomatically: Boolean = true,
    /** With a local model, if there is one. */
    val summarizeAutomatically: Boolean = true,
    val labelSpeakers: Boolean = true,
    /**
     * Computers only: which kinds also record what the computer plays, such as the other side of a call. Off for
     * classes, so a video or game running during a lecture does not end up in it.
     */
    val computerAudioFor: Set<RecordingKind> = setOf(RecordingKind.Meeting),
    /** The computer that does the heavy work for this device. */
    val computer: Pairing? = null,
    val useMobileData: Boolean = false,
    /** Phone only: also keep the audio in the shared Recordings folder, which survives uninstalling Glaud. */
    val keepSecondCopy: Boolean = true,
    /** Computers only: does the heavy work for paired devices. */
    val receiveFromPhone: Boolean = false,
    /** Computers only: id of the user's own relay script, which carries recordings when no network connects the two. */
    val relay: String? = null,
)
