package app.glaud.recording

import app.glaud.audio.Signal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecordingWatchTest {
    private val alerts = ArrayList<String>()
    private var cleared = 0
    private var free = Long.MAX_VALUE
    private var second = 0L
    private val watch = RecordingWatch(silenceMs = 7_000, silence = "silence", computerSilence = "computer", freeBytes = { free }, clear = { cleared++ }) { title, text -> alerts += "$second: $title. $text" }

    private val fine = LiveRecording("a")
    private val silent = fine.copy(signal = Signal.Silent)

    private fun watch(live: LiveRecording?, seconds: Int, blocked: String? = null, onCall: Boolean = false) = repeat(seconds) {
        watch.check(live, blocked, onCall, now = second * 1_000)
        second++
    }

    @Test
    fun staysQuietWhileAllIsWell() {
        watch(null, 100)
        watch(fine, 3_600)
        watch(silent, 5) // a short silence
        watch(fine.copy(paused = true, signal = Signal.Silent), 100) // a pause is not a problem at first
        assertTrue(alerts.isEmpty(), "$alerts")
        assertEquals(0, cleared)
    }

    @Test
    fun saysWhenSoundIsLostAndRepeatsIt() {
        watch(fine, 10)
        watch(silent, 200)
        assertEquals(listOf("17: Check your recording. silence", "197: Check your recording. silence"), alerts)
        watch(fine, 10)
        assertEquals(1, cleared)
        watch(fine.copy(problem = Problem.Microphone), 10)
        assertEquals("227: Check your recording. ${Problem.Microphone.message}", alerts.last())
    }

    @Test
    fun doesNotRepeatItselfDuringACall() {
        watch(silent, 600, onCall = true)
        assertEquals(listOf("7: Check your recording. silence"), alerts)
    }

    @Test
    fun cannotWaitWhenThePhoneIsAboutToFreezeGlaud() {
        watch(silent, 9)
        watch(silent, 5, blocked = "blocked")
        assertEquals(listOf("7: Check your recording. silence", "9: Check your recording. blocked"), alerts)
    }

    @Test
    fun saysOnceWhenNothingComesFromTheComputer() {
        val alone = fine.copy(computerHeard = false)
        watch(alone, 50)
        watch(alone.copy(paused = true), 100) // waiting for the call to begin
        watch(alone, 300)
        assertEquals(listOf("210: Only the microphone so far. computer"), alerts)
        watch(fine.copy(computerHeard = true), 300)
        assertEquals(1, alerts.size)
        watch(alone, 300) // other headphones, for example
        assertEquals("810: Only the microphone so far. computer", alerts.last())
        assertEquals(2, alerts.size)
    }

    @Test
    fun remindsAboutAForgottenPause() {
        watch(fine.copy(paused = true), 400)
        assertEquals(listOf(180, 360), alerts.map { it.substringBefore(':').toInt() })
        watch(fine, 1)
        watch(fine.copy(paused = true), 100)
        assertEquals(2, alerts.size)
    }

    @Test
    fun saysOncePerRecordingThatTheStorageIsAlmostFull() {
        free = 100L shl 20
        watch(fine, 300)
        assertEquals(listOf("0: Storage is almost full. There is room for about 6 hours of recording. Free up some space."), alerts)
        watch(null, 1)
        free = 20L shl 20
        watch(fine, 300)
        assertEquals("301: Storage is almost full. There is room for less than two hours of recording. Free up some space.", alerts.last())
        assertEquals(2, alerts.size)
    }
}
