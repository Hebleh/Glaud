package app.glaud.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Turns raw audio into a meter value and a warning when the speaker is too far away or the mic is blocked. */
internal class SignalMeter {
    private val leveler = SpeechLeveler()
    private var silentSamples = 0L

    fun measure(samples: ShortArray): Pair<Float, Signal> {
        var sum = 0f
        var peak = 0f
        for (sample in samples) {
            val x = sample / 32768f
            sum += x * x
            peak = max(peak, abs(x))
        }
        if (samples.isNotEmpty()) leveler.observe(sqrt(sum / samples.size))
        silentSamples = if (peak < 2f / 32768f) silentSamples + samples.size else 0
        val speech = leveler.speechLevelDb
        val signal = when {
            silentSamples > SAMPLE_RATE * 3 -> Signal.Silent
            speech != null && speech < QUIET_DB -> Signal.Quiet
            else -> Signal.Good
        }
        return ((toDb(peak) + 60f) / 60f).coerceIn(0f, 1f) to signal
    }

    private companion object {
        const val QUIET_DB = -52f
    }
}
