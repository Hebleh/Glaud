package app.glaud.store

import app.glaud.data.Recording
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs

/** Names that this recording could get as well. First from the same time of the week, where the same class usually is, then the latest. */
fun suggestNames(recording: Recording, all: List<Recording>, count: Int = 4): List<String> {
    fun timeOf(some: Recording): ZonedDateTime = Instant.ofEpochMilli(some.createdAtMs).atZone(ZoneId.systemDefault())
    val time = timeOf(recording)
    fun isSameSlot(other: Recording) = timeOf(other).let { it.dayOfWeek == time.dayOfWeek && abs(it.toLocalTime().toSecondOfDay() - time.toLocalTime().toSecondOfDay()) <= 45 * 60 }
    return all.filter { !it.isUnnamed }
        .sortedWith(compareByDescending(::isSameSlot).thenByDescending { it.kind == recording.kind }.thenByDescending { it.createdAtMs })
        .map { it.title }.distinct().take(count)
}
