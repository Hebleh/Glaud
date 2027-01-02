package app.glaud.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PicturePositionTest {
    private val start = 1_000_000_000_000
    private fun recording(durationMs: Long?, vararg clock: ClockPoint) = Recording("20260901-090000-abcd", "Biology", RecordingKind.Class, start, durationMs, clock = clock.toList())

    @Test
    fun findsTheMomentAroundPausesAndGaps() {
        // Recorded for ten minutes, paused for five, and recorded for another ten.
        val paused = recording(1_200_000, ClockPoint(0, start), ClockPoint(600_000, start + 900_000))
        fun at(minutes: Double) = paused.positionOf(start + (minutes * 60_000).toLong()) / 60_000.0
        assertEquals(listOf(0.0, 4.0, 10.0, 10.0, 10.0, 15.0, 20.0, 20.0), listOf(-3.0, 4.0, 10.0, 12.5, 15.0, 20.0, 25.0, 60.0).map(::at))
        fun away(minutes: Double) = paused.distanceTo(start + (minutes * 60_000).toLong()) / 60_000.0
        assertEquals(listOf(3.0, 0.0, 0.0, 0.0, 35.0), listOf(-3.0, 0.0, 12.5, 25.0, 60.0).map(::away))
        fun running(minutes: Double) = paused.wasRunningAt(start + (minutes * 60_000).toLong())
        assertEquals(listOf(false, true, true, false, true, true, false), listOf(-3.0, 0.0, 9.0, 12.5, 15.0, 24.0, 26.0).map(::running))
    }

    @Test
    fun aRunningRecordingEndsNow() {
        val running = recording(null, ClockPoint(0, start))
        assertEquals(60_000, running.positionOf(start + 61_000, lengthMs = 60_000))
        assertEquals(0, running.distanceTo(start + 3_600_000))
        val resumed = recording(null, ClockPoint(0, start), ClockPoint(600_000, start + 4_200_000)) // after an hour of pause
        assertEquals(0, resumed.distanceTo(start + 1_800_000), "in the pause")
        assertEquals(listOf(true, false, true), listOf(300_000L, 1_800_000L, 9_000_000L).map { resumed.wasRunningAt(start + it) })
    }

    @Test
    fun olderRecordingsKnowEnough() {
        val old = recording(1_200_000).copy(gaps = listOf(Gap(900_000, 60_000), Gap(600_000, 300_000)))
        assertEquals(300_000, old.positionOf(start + 300_000))
        assertEquals(600_000, old.positionOf(start + 700_000), "in the gap")
        assertEquals(660_000, old.positionOf(start + 960_000))
        assertEquals(1_000_000, old.positionOf(start + 1_360_000), "after both gaps")
        // Started by an older version, and continued by this one an hour later.
        val continued = old.copy(durationMs = 1_800_000, clock = listOf(ClockPoint(1_200_000, start + 7_200_000)))
        assertEquals(300_000, continued.positionOf(start + 300_000))
        assertEquals(1_260_000, continued.positionOf(start + 7_260_000))
    }

    @Test
    fun nobodyKnowsWhenImportedAudioWasMade() {
        val imported = recording(1_200_000).copy(imported = true)
        assertEquals(Long.MAX_VALUE, imported.distanceTo(start + 60_000), "it only came here at that time")
        assertFalse(imported.wasRunningAt(start + 60_000))
        assertEquals(0, imported.positionOf(start + 60_000))
        val continued = imported.copy(durationMs = 1_800_000, clock = listOf(ClockPoint(1_200_000, start + 7_200_000)))
        assertEquals(0, continued.distanceTo(start + 7_260_000))
        assertEquals(1_260_000, continued.positionOf(start + 7_260_000))
    }

    @Test
    fun fileNamesKeepWholeShortTitles() {
        val longTitle = "a".repeat(70)
        val long = recording(null).copy(title = longTitle)
        assertEquals(longTitle, long.title)
        assertTrue(long.fileName.startsWith("a".repeat(60)))
        assertFalse(long.fileName.startsWith("a".repeat(61)))

        val emoji = recording(null).copy(title = "a".repeat(59) + "😀")
        val short = emoji.fileName.substringBefore(", ")
        assertTrue(short.length <= 60)
        assertFalse(short.last().code in 0xD800..0xDBFF)
        assertFalse(short.endsWith(' '))
    }
}
