package app.glaud.data

import kotlin.math.max
import kotlinx.serialization.Serializable

/** A photo or screenshot that belongs to a moment in a recording. */
@Serializable
data class Picture(
    /** Its name in the recording's `pictures` folder. */
    val file: String,
    /** Where it belongs in the recording. */
    val atMs: Long,
    /** Null if nothing says when it was taken. */
    val takenAtMs: Long? = null,
)

/** At [atMs] in a recording, the clock on the wall said [timeMs]. */
@Serializable
data class ClockPoint(val atMs: Long, val timeMs: Long)

/** Recordings from before Glaud kept these only know when they started and what is missing. Empty if nobody knows when it was made. */
internal val Recording.clockPoints: List<ClockPoint>
    get() {
        if (imported) return clock
        val known = clock.firstOrNull()?.atMs ?: Long.MAX_VALUE
        var lost = 0L
        val guessed = listOf(ClockPoint(0, createdAtMs)) + gaps.sortedBy { it.atMs }.map {
            lost += it.lostMs
            ClockPoint(it.atMs, createdAtMs + it.atMs + lost)
        }
        return guessed.filter { it.atMs < known } + clock
    }

/**
 * Where in this recording it was [timeMs] by the clock. In a pause that is where the pause began, before the start it is
 * the start, and after the end it is the end. A running recording is [lengthMs] long by now.
 */
fun Recording.positionOf(timeMs: Long, lengthMs: Long = durationMs ?: Long.MAX_VALUE): Long {
    val points = clockPoints
    val index = points.indexOfLast { it.timeMs <= timeMs }
    if (index < 0) return 0
    val end = points.getOrNull(index + 1)?.atMs ?: lengthMs
    return (points[index].atMs + timeMs - points[index].timeMs).coerceIn(0, max(0, end))
}

/** Whether this was recording when it was [timeMs] by the clock, and not in a pause. One that is still running is so since its last pause. */
fun Recording.wasRunningAt(timeMs: Long): Boolean {
    val points = clockPoints
    val index = points.indexOfLast { it.timeMs <= timeMs }
    if (index < 0) return false
    val end = points.getOrNull(index + 1)?.atMs ?: durationMs ?: return true
    return timeMs - points[index].timeMs <= end - points[index].atMs
}

/**
 * How long before the start or after the end of this recording it was [timeMs] by the clock. Zero if it was in between, and
 * endless if nobody knows when it was made.
 */
fun Recording.distanceTo(timeMs: Long, lengthMs: Long = durationMs ?: Long.MAX_VALUE): Long {
    val points = clockPoints
    val start = points.firstOrNull()?.timeMs ?: return Long.MAX_VALUE
    if (timeMs < start) return start - timeMs
    if (lengthMs == Long.MAX_VALUE) return 0
    return max(0, timeMs - points.last().timeMs - max(0, lengthMs - points.last().atMs))
}
