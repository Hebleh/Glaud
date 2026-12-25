package app.glaud.recording

import app.glaud.audio.Signal
import app.glaud.data.Recording

/**
 * Decides when to interrupt someone because of their recording: soon after sound starts getting lost, and again every
 * few minutes while that goes on. Call [check] about once a second, also while nothing is being recorded.
 */
class RecordingWatch(
    /** How long total silence may last. On computers, noise filters cause it whenever nobody speaks. */
    private val silenceMs: Long,
    private val silence: String,
    /** What to say when a computer records its own sound, but there is none. That is normal in a meeting without a call. */
    private val computerSilence: String = "",
    private val freeBytes: () -> Long,
    private val clear: () -> Unit = {},
    private val alert: (title: String, text: String) -> Unit,
) {
    private var problemSince: Long? = null
    private var alerted: String? = null
    private var alertedAt = 0L
    private var pausedSince: Long? = null
    private var computerSilentSince: Long? = null
    private var computerAlerted = false
    private var spaceCheckedAt: Long? = null
    private var spaceAlerted = false

    /**
     * [blocked] is trouble with the device itself that leaves only seconds to say so. While [onCall], saying it once is
     * enough, because the phone is at the user's ear.
     */
    fun check(live: LiveRecording?, blocked: String? = null, onCall: Boolean = false, now: Long = steadyClockMs()) {
        checkSound(live, blocked, onCall, now)
        checkPause(live, now)
        checkComputer(live, now)
        checkSpace(live, now)
    }

    private fun checkSound(live: LiveRecording?, blocked: String?, onCall: Boolean, now: Long) {
        val silent = live?.signal == Signal.Silent && !live.paused
        val problem = if (live == null) null else blocked ?: live.problem?.message ?: silence.takeIf { silent }
        if (problem == null) {
            if (alerted != null && live != null) clear()
            problemSince = null
            alerted = null
            return
        }
        val since = problemSince ?: now.also { problemSince = it }
        val patience = if (blocked != null) 0 else if (live?.problem != null) PROBLEM_MS else silenceMs
        val due = if (problem != alerted) now - since >= patience else !onCall && now - alertedAt >= REMIND_MS
        if (!due) return
        alerted = problem
        alertedAt = now
        alert("Check your recording", problem)
    }

    private fun checkPause(live: LiveRecording?, now: Long) {
        if (live?.paused != true) {
            pausedSince = null
        } else if (now - (pausedSince ?: now.also { pausedSince = it }) >= REMIND_MS) {
            pausedSince = now
            alert("Recording is still paused", "Nothing is being recorded until you press Resume.")
        }
    }

    /** Says it once, and again only if the sound had come back in between. */
    private fun checkComputer(live: LiveRecording?, now: Long) {
        if (live?.computerHeard != false) computerAlerted = false
        if (live?.computerHeard != false || live.paused || computerAlerted) {
            computerSilentSince = null
        } else if (now - (computerSilentSince ?: now.also { computerSilentSince = it }) >= COMPUTER_MS) {
            computerAlerted = true
            alert("Only the microphone so far", computerSilence)
        }
    }

    private fun checkSpace(live: LiveRecording?, now: Long) {
        if (live == null) {
            spaceCheckedAt = null
            spaceAlerted = false
            return
        }
        if (spaceAlerted || spaceCheckedAt.let { it != null && now - it < 60_000 }) return
        spaceCheckedAt = now
        val free = freeBytes()
        if (free >= LOW_SPACE) return
        spaceAlerted = true
        val room = if (free < 2 * BYTES_PER_HOUR) "less than two hours" else "about ${free / BYTES_PER_HOUR} hours"
        alert("Storage is almost full", "There is room for $room of recording. Free up some space.")
    }

    private companion object {
        const val PROBLEM_MS = 7_000L // on top of the few seconds it takes to notice
        const val REMIND_MS = 3 * 60_000L
        const val COMPUTER_MS = 60_000L
        const val LOW_SPACE = 300L shl 20
        const val BYTES_PER_HOUR = 15L shl 20
    }
}
