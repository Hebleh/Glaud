package app.glaud.data

import kotlin.test.Test
import kotlin.test.assertEquals

class TranscriptTest {
    @Test
    fun formatsTimestamps() {
        assertEquals("00:00", formatTimestamp(0))
        assertEquals("59:59", formatTimestamp(3_599_999))
        assertEquals("1:00:00", formatTimestamp(3_600_000))
    }

    @Test
    fun rendersNamedUnnamedAndUnknownSpeakers() {
        val transcript = Transcript(
            segments = listOf(
                Segment(0, 2_000, "Morning everyone.", speaker = 0),
                Segment(65_000, 66_000, "Hi.", speaker = 1),
                Segment(70_000, 71_000, "Door slams."),
            ),
            speakers = listOf(Speaker(0, "Dr. Lee"), Speaker(1)),
        )
        assertEquals("[00:00] Dr. Lee: Morning everyone.\n[01:05] Speaker 2: Hi.\n[01:10] Door slams.", transcript.toText())
    }
}
