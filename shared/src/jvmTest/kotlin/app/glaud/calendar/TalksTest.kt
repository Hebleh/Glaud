package app.glaud.calendar

import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Talks of students that a language model made up, so nobody wrote them with the rules of [findAppointments] in mind. People
 * read them and noted in talks.txt what is right. Where Glaud does not see an agreement, that says "missed".
 */
class TalksTest {
    private class Talk(val expected: String, val lines: List<String>)

    private val talks = javaClass.getResource("/talks.txt")!!.readText().split(Regex("(?m)^# ")).filter { it.isNotBlank() }
        .map { Talk(it.lines().first(), it.lines().drop(1).filter(String::isNotBlank)) }

    private fun found(talk: Talk): List<String> {
        val names = talk.lines.map { it.substringBefore(": ") }.distinct()
        var at = 0L
        val segments = talk.lines.map { line ->
            val text = line.substringAfter(": ")
            Segment(at, at + text.length * 65L, text, names.indexOf(line.substringBefore(": "))).also { at = it.endMs + 300 }
        }
        return findAppointments(Transcript(segments, names.indices.map { Speaker(it) }), LocalDateTime.of(2026, 9, 1, 9, 0))
            .map { listOfNotNull(if (it.agreed) "agreed" else "open", it.day, it.time).joinToString(" ") }
    }

    @Test
    fun nothingIsAgreedOnThatPeopleDidNotAgreeOn() {
        for (talk in talks.filter { !it.expected.startsWith("agreed") }) assertEquals(emptyList(), found(talk).filter { it.startsWith("agreed") }, talk.lines.joinToString("\n"))
    }

    @Test
    fun findsWhatPeopleAgreedOn() {
        assertEquals(true, talks.size > 60)
        for (talk in talks.filter { it.expected.startsWith("agreed") || it.expected.startsWith("open") }) assertEquals(listOf(talk.expected), found(talk), talk.lines.joinToString("\n"))
    }
}
