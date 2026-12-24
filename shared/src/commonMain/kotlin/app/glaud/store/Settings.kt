package app.glaud.store

import app.glaud.sync.Pairing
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
    /** Id of the on-device model used for summaries and questions, see [app.glaud.ai.ModelCatalog]. */
    val summaryModel: String = "gemma-e4b",
    val transcribeAutomatically: Boolean = true,
    val summarizeAutomatically: Boolean = true,
    val labelSpeakers: Boolean = true,
    /**
     * Computers only: which kinds also record what the computer plays, such as the other side of a call. Off for
     * classes, so a video or game running during a lecture does not end up in it.
     */
    val computerAudioFor: Set<RecordingKind> = setOf(RecordingKind.Meeting),
    /** Phone only: the computer that does the heavy work. */
    val computer: Pairing? = null,
    val useMobileData: Boolean = false,
    /** Phone only: also keep the audio in the shared Recordings folder, which survives uninstalling Glaud. */
    val keepSecondCopy: Boolean = true,
    /** Computers only. */
    val receiveFromPhone: Boolean = false,
)
