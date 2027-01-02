package app.glaud.data

import kotlinx.serialization.Serializable

@Serializable
data class Segment(val startMs: Long, val endMs: Long, val text: String, val speaker: Int? = null)

/** A voice heard in one recording. [voiceprint] lets it be recognized again in other recordings. */
@Serializable
data class Speaker(
    val id: Int,
    /** Null as long as nobody knows, and empty if the user said that it is nobody in particular. */
    val name: String? = null,
    val voiceprint: List<Float> = emptyList(),
) {
    val label: String get() = name?.ifEmpty { null } ?: "Speaker ${id + 1}"
}

/** [terms] are those that the recording had when this was written. */
@Serializable
data class Transcript(val segments: List<Segment>, val speakers: List<Speaker> = emptyList(), val terms: List<String> = emptyList()) {
    fun speakerLabel(segment: Segment): String? = speakers.find { it.id == segment.speaker }?.label

    /** How long each speaker talks between two moments. */
    fun talkTimes(fromMs: Long = 0, untilMs: Long = Long.MAX_VALUE): Map<Int, Long> = segments.filter { it.speaker != null }.groupBy { it.speaker!! }
        .mapValues { (_, said) -> said.sumOf { (minOf(it.endMs, untilMs) - maxOf(it.startMs, fromMs)).coerceAtLeast(0) } }.filterValues { it > 0 }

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
