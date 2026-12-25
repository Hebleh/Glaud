package app.glaud.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@SerialName("app.glaud.data.Segment")
data class Segment(val startMs: Long, val endMs: Long, val text: String, val speaker: Int? = null)

/** A voice heard in one recording. [voiceprint] lets it be recognized again in later recordings. */
@Serializable
@SerialName("app.glaud.data.Speaker")
data class Speaker(val id: Int, val name: String? = null, val voiceprint: List<Float> = emptyList()) {
    val label: String get() = name ?: "Speaker ${id + 1}"
}

@Serializable
@SerialName("app.glaud.data.Transcript")
data class Transcript(val segments: List<Segment>, val speakers: List<Speaker> = emptyList()) {
    fun speakerLabel(segment: Segment): String? = speakers.find { it.id == segment.speaker }?.label

    /** One line per segment, e.g. `[01:05] Speaker 1: Hello`. */
    fun toText(): String = segments.joinToString("\n", transform = ::lineOf)

    fun lineOf(segment: Segment): String {
        val speaker = speakerLabel(segment)?.let { "$it: " }.orEmpty()
        return "[${formatTimestamp(segment.startMs)}] $speaker${segment.text}"
    }
}

/** `mm:ss`, or `h:mm:ss` from one hour up. */
fun formatTimestamp(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600 / 60).toString().padStart(2, '0')
    val seconds = (totalSeconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:$minutes:$seconds" else "$minutes:$seconds"
}
