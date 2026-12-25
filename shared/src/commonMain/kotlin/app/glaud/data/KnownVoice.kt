package app.glaud.data

import kotlinx.serialization.Serializable

/** Someone the user has named. Recognized automatically in later recordings. */
@Serializable
data class KnownVoice(val name: String, val voiceprint: List<Float>)
