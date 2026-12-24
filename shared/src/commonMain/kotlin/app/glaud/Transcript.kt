package app.glaud

data class Segment(val startMs: Long, val text: String, val speaker: String? = null)

data class Transcript(val title: String, val segments: List<Segment>) {
    /** One line per segment, e.g. `[01:05] Speaker 1: Hello`. */
    fun toText(): String = segments.joinToString("\n") { segment ->
        val speaker = segment.speaker?.let { "$it: " }.orEmpty()
        "[${formatTimestamp(segment.startMs)}] $speaker${segment.text}"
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
