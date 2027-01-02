package app.glaud.data

import java.time.Instant
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Sound that was recorded in one go: from [fromMs] to [toMs] in the recording [id]. When it began, the clock on the wall said [timeMs]. */
data class Stretch(val id: String, val fromMs: Long, val toMs: Long, val timeMs: Long) {
    val lengthMs: Long get() = toMs - fromMs
    val endTimeMs: Long get() = timeMs + lengthMs

    /** The part of it between two times on the clock, or null if there is none. */
    internal fun between(startMs: Long, endMs: Long): Stretch? {
        val start = max(startMs, timeMs)
        val end = min(endMs, endTimeMs)
        return if (start < end) Stretch(id, fromMs + start - timeMs, fromMs + end - timeMs, start) else null
    }

    internal fun without(startMs: Long, endMs: Long): List<Stretch> = listOfNotNull(between(Long.MIN_VALUE, startMs), between(endMs, Long.MAX_VALUE))
}

/** What was really recorded, in its order. A pause or a gap begins a new stretch, and the silence during a call belongs to none. */
private fun Recording.stretches(): List<Stretch> {
    val known = clockPoints.ifEmpty { listOf(ClockPoint(0, createdAtMs)) }
    val points = listOf(ClockPoint(0, known[0].timeMs - known[0].atMs)).filter { known[0].atMs > 0 } + known
    val all = points.zip(points.drop(1).map { it.atMs } + (durationMs ?: 0)) { point, end -> Stretch(id, point.atMs, end, point.timeMs) }
    val heard = gaps.filter { it.silent }.fold(all.filter { it.lengthMs > 0 }) { left, call ->
        left.flatMap { stretch -> (stretch.timeMs + call.atMs - stretch.fromMs).let { stretch.without(it, it + call.lostMs) } }
    }
    return heard.ifEmpty { all }
}

/** False for audio from another app, because nothing says when that was made. */
val Recording.isTimeKnown: Boolean get() = clockPoints.isNotEmpty()

/** How much time was between two recordings, whichever came first. Zero if both ran at some time, and endless if nobody knows. */
fun Recording.apartFrom(other: Recording): Long =
    if (isTimeKnown && other.isTimeKnown) min(distanceTo(other.createdAtMs), other.distanceTo(createdAtMs)) else Long.MAX_VALUE

/** Two recordings as one, see [combinationOf]. */
class Combination(
    /** The new one. It gets its id from the library. */
    val recording: Recording,
    /** The sound that it is made of, in this order. */
    val stretches: List<Stretch>,
    /** What neither of the two has, where one of them takes over from the other. */
    val gaps: List<Gap>,
    /** The ids of the two. */
    val parts: List<String>,
) {
    /** False if everything in the other one is in the main one already. */
    val addsSomething: Boolean get() = stretches.any { it.id != parts[0] }
}

/**
 * Makes one recording out of two, for when a device gave up and another one went on. Whatever [main] has comes from there,
 * and the [other] one fills its holes. Notes, names and pictures of both stay at their moment.
 *
 * @param otherFirst only counts if nobody knows when one of them was made
 * @param missed what the listener remembers of the time between them. It becomes a note there.
 */
fun combinationOf(main: Recording, other: Recording, otherFirst: Boolean = false, missed: String = ""): Combination {
    val known = main.isTimeKnown && other.isTimeKnown
    var mine = main.stretches()
    var theirs = other.stretches()
    if (!known) { // one right after the other
        val apart = if (otherFirst) mine.first().timeMs - theirs.last().endTimeMs else mine.last().endTimeMs - theirs.first().timeMs
        if (other.isTimeKnown) mine = mine.map { it.copy(timeMs = it.timeMs - apart) } else theirs = theirs.map { it.copy(timeMs = it.timeMs + apart) }
    }
    val all = ArrayList(mine)
    var next = 0
    for ((holeAt, stretch) in theirs.flatMap { it.fillingHolesOf(mine) }) { // never changes the order within one of the two, even if a clock was wrong
        while (next < all.size && all[next].timeMs <= holeAt) next++
        all.add(next++, stretch)
    }

    val starts = all.runningFold(0L) { at, stretch -> at + stretch.lengthMs }
    val gaps = ArrayList<Gap>()
    val between = ArrayList<Gap>()
    for ((index, stretch) in all.withIndex()) {
        val before = all.getOrNull(index - 1)
        val own = (if (stretch.id == main.id) main else other).gaps.filterNot { it.silent }
        if (if (before == null) stretch.fromMs == 0L else before.id == stretch.id && before.toMs == stretch.fromMs) {
            // As it was. What was a pause there is not missing here either.
            own.find { abs(it.atMs - stretch.fromMs) < NEAR_MS }?.let { gaps += it.copy(atMs = starts[index]) }
        } else if (before != null) {
            val isBetween = before.id != stretch.id
            val lost = if (isBetween && !known) Gap.UNKNOWN else stretch.timeMs - before.endTimeMs
            if (lost >= NEAR_MS || lost == Gap.UNKNOWN) (if (isBetween) between else gaps) += Gap(starts[index], lost)
        }
        gaps += own.filter { it.atMs in stretch.fromMs + NEAR_MS..stretch.toMs - NEAR_MS }.map { it.copy(atMs = starts[index] + it.atMs - stretch.fromMs) }
    }

    val createdAtMs = all.first().timeMs
    val folder = main.folder ?: other.folder
    val named = listOf(main, other).find { it.isNamed && !it.imported } ?: main.takeIf { main.imported && other.imported }
    val bare = Recording(
        id = "", named?.title ?: defaultTitle(main.kind, Instant.ofEpochMilli(createdAtMs), folder), main.kind, createdAtMs, durationMs = starts.last(),
        gaps = (gaps + between).sortedBy { it.atMs }, clock = all.mapIndexed { index, stretch -> ClockPoint(starts[index], stretch.timeMs) }, folder = folder,
    )

    /** The same moment in the new one. If that sound was left out, the other one has it. */
    fun Recording.moved(atMs: Long): Long {
        val index = all.indexOfFirst { it.id == id && atMs in it.fromMs..it.toMs }
        if (index >= 0) return starts[index] + atMs - all[index].fromMs
        val stretch = (if (id == main.id) mine else theirs).run { lastOrNull { it.fromMs <= atMs } ?: first() }
        return bare.positionOf(stretch.timeMs + atMs - stretch.fromMs)
    }
    fun <T> fromBoth(of: Recording.() -> List<T>) = listOf(main, other).flatMap { one -> one.of() }.distinct()
    val note = between.maxByOrNull { it.lostMs }?.let { Mark(it.atMs, missed.trim()) }?.takeIf { it.note.isNotEmpty() }
    val recording = bare.copy(
        marks = (fromBoth { marks.map { it.copy(atMs = moved(it.atMs)) } } + listOfNotNull(note)).sortedBy { it.atMs },
        talking = fromBoth { talking.map { it.copy(atMs = moved(it.atMs)) } }.sortedBy { it.atMs },
        pictures = fromBoth { pictures.map { it.copy(atMs = moved(it.atMs)) } }.distinctBy { it.file }.sortedBy { it.atMs },
        imported = !main.isTimeKnown && !other.isTimeKnown,
    )
    return Combination(if (recording.imported) recording.copy(clock = emptyList()) else recording, all, between, listOf(main.id, other.id))
}

/**
 * The parts of this stretch that [mine] have nothing for, and when those begin. Each part starts a little early and ends a
 * little late where it can, because two clocks never quite agree, and it is better to hear a word twice than not at all.
 */
private fun Stretch.fillingHolesOf(mine: List<Stretch>): List<Pair<Long, Stretch>> =
    mine.fold(listOf(this)) { left, taken -> left.flatMap { it.without(taken.timeMs, taken.endTimeMs) } }
        .filter { it.lengthMs >= NEAR_MS }.map { hole -> hole.timeMs to between(hole.timeMs - OVERLAP_MS, hole.endTimeMs + OVERLAP_MS)!! }

/** Less than this is no gap, and not worth filling. */
private const val NEAR_MS = 1_000L

/** Android only corrects its clock once that is two seconds off, so two phones can be four apart. */
private const val OVERLAP_MS = 5_000L
