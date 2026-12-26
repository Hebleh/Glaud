package app.glaud.sync

import app.glaud.data.KnownVoice
import app.glaud.data.Recording
import app.glaud.data.Transcript
import kotlinx.serialization.Serializable

/** Where else the computer can be reached at the moment. */
@Serializable
class Hello(val hosts: List<String> = emptyList(), val relay: String? = null)

/** Sent along with the audio. */
@Serializable
class Upload(val recording: Recording, val audioBytes: Long, val voices: List<KnownVoice>)

/** [missingPictures] are the ones that the recording mentions but the computer does not have yet. */
@Serializable
class UploadStatus(val receivedBytes: Long, val missingPictures: List<String> = emptyList())

/** What the computer has so far. The transcript comes as soon as it is written, and [done] says that nothing will follow. */
@Serializable
class RemoteResult(
    val done: Boolean,
    val transcript: Transcript? = null,
    val summary: String? = null,
    val error: String? = null,
    val summaryError: String? = null,
    /** Of those that the computer recognized, because the sender may not know them. */
    val voices: List<KnownVoice> = emptyList(),
)
