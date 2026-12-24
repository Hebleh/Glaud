package app.glaud

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TranscriptTest {
    private val transcript = Transcript(
        title = "Standup",
        segments = listOf(
            Segment(0, "Morning everyone.", speaker = "Speaker 1"),
            Segment(65_000, "The | build is green."),
        ),
    )

    @Test
    fun formatsTimestamps() {
        assertEquals("00:00", formatTimestamp(0))
        assertEquals("59:59", formatTimestamp(3_599_999))
        assertEquals("1:00:00", formatTimestamp(3_600_000))
    }

    @Test
    fun rendersSegmentsWithAndWithoutSpeaker() {
        assertEquals(
            "[00:00] Speaker 1: Morning everyone.\n[01:05] The | build is green.",
            transcript.toText(),
        )
    }

    @Test
    fun everyTemplateKeepsTheWholeTranscript() {
        SummaryTemplate.entries.forEach { template ->
            val prompt = buildSummaryPrompt(transcript, template)
            assertTrue(template.instructions in prompt)
            assertTrue(prompt.endsWith("<transcript>\n${transcript.toText()}\n</transcript>"))
        }
    }
}
