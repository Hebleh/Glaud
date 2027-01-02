package app.glaud.sync

import app.glaud.data.Folder
import app.glaud.data.KnownVoice
import app.glaud.data.Recording
import app.glaud.data.Transcript
import app.glaud.store.Library
import kotlinx.serialization.Serializable

/** Where else the computer can be reached at the moment. */
@Serializable
class Hello(val hosts: List<String> = emptyList(), val relay: String? = null)

/** All folders and voices of one device. Two that meet tell each other, and have the same ones afterwards. */
@Serializable
class Known(val folders: List<Folder> = emptyList(), val voices: List<KnownVoice> = emptyList())

internal fun Library.known() = Known(folders.withGone, voices.withForgotten)

internal fun Library.learn(known: Known) {
    voices.learn(known.voices)
    folders.learn(known.folders)
}

/** Sent along with the audio. The text needs the terms in the folders, and through the relay there is no other way for them. */
@Serializable
class Upload(val recording: Recording, val audioBytes: Long, val voices: List<KnownVoice>, val folders: List<Folder> = emptyList())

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
    val folders: List<Folder> = emptyList(),
)
