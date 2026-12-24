package app.glaud.store

import app.glaud.sync.Pairing
import kotlinx.serialization.Serializable

enum class ChatApp(val label: String, val url: String) {
    Gemini("Gemini", "https://gemini.google.com/app"),
    ChatGpt("ChatGPT", "https://chatgpt.com/"),
    Claude("Claude", "https://claude.ai/new"),
}

/** A model server of the user's own, such as LM Studio on the PC at home. Anything with the OpenAI chat API will do. */
@Serializable
data class OwnServer(val address: String, val model: String, val key: String = "", val contextTokens: Int = 32_000)

@Serializable
data class Settings(
    val defaultKind: RecordingKind = RecordingKind.Class,
    val chatApp: ChatApp = ChatApp.Gemini,
    /** Computers only: does the summaries and answers instead of the model on this device whenever it can be reached. */
    val ownServer: OwnServer? = null,
    val transcribeAutomatically: Boolean = true,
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
