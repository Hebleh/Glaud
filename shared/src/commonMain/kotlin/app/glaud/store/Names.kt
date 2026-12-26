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
    return all.filter { it.id != recording.id && !it.isUnnamed }
        .sortedWith(compareByDescending(::isSameSlot).thenByDescending { it.kind == recording.kind }.thenByDescending { it.createdAtMs })
        .map { it.title }.distinctBy { it.lowercase() }.take(count)
}

/**
 * The names and terms for [recording] once it is called [name]. They belong to the name, so they come from the latest
 * recording that has it. If there is none, such as after a typo, the recording keeps its own.
 */
fun termsFor(name: String, recording: Recording, all: List<Recording>): List<String> {
    if (name == recording.title) return recording.terms
    val latest = all.filter { it.id != recording.id && it.title.equals(name, ignoreCase = true) }.maxByOrNull { it.createdAtMs }
    return latest?.terms ?: recording.terms
}

/** What someone typed as a list, one after the other. Longer lists cost more than they help, because then almost everything sounds like one of them. */
fun readTerms(typed: String): List<String> =
    typed.split(',', ';', '\n').map { it.trim().take(60) }.filter { it.any(Char::isLetterOrDigit) }.distinct().take(MOST_TERMS)

const val MOST_TERMS = 100
