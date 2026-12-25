package app.glaud.ui

import app.glaud.data.formatTimestamp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimestampTest {
    @Test
    fun readsWhatGlaudWrites() {
        for (seconds in listOf(0L, 59, 60, 761, 3_599, 3_600, 3_723, 36_000)) assertEquals(seconds * 1_000, parseTimestamp(formatTimestamp(seconds * 1_000)))
        assertEquals(761_000, parseTimestamp(" 12.41 "))
        assertEquals(5_400_000, parseTimestamp("90:00"))
        for (text in listOf("", "12", "12:60", "-1:00", "1:2:3:4", "ten", "12:", "1:75:00")) assertNull(parseTimestamp(text), text)
    }
}
