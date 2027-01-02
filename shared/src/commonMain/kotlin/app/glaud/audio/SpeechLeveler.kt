package app.glaud.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

private const val BLOCK = SAMPLE_RATE / 10 // 100 ms
private const val TARGET = 0.1f // about -20 dBFS, a normal close-up speaking level
private const val MAX_GAIN = 63f // +36 dB
private const val SILENCE = 1e-5f

/**
 * Brings a far-away speaker up to a normal level, for transcription and playback. The stored recording is
 * never altered. The gain follows speech only, so room noise is not pumped up during pauses.
 */
class SpeechLeveler {
    private var noise = 0f
    private var speech = 0f
    private var gain = 1f

    /** Estimated level of the person talking, in dBFS, or null until speech has been heard. */
    val speechLevelDb: Float? get() = if (speech > 0f) toDb(speech) else null

    private val wanted get() = if (speech > 0f) (TARGET / speech).coerceIn(1f, MAX_GAIN) else 1f

    /** Updates the level estimate without changing the audio. */
    fun observe(samples: FloatArray, from: Int = 0, to: Int = samples.size) {
        if (to <= from) return
        observe(loudness(samples, from, to))
    }

    /** The same, for about a tenth of a second whose average loudness is [rms]. */
    fun observe(rms: Float) {
        if (rms < SILENCE) return
        // The noise floor drops at once and climbs slowly, so it settles on the quiet gaps between words.
        noise = if (noise == 0f) rms else min(rms, noise * 1.02f)
        if (rms > noise * 2f) {
            // Counted in decibels. Otherwise a single bump against the table would hide a quiet voice for the next ten seconds.
            val rate = if (rms > speech) 0.3f else 0.05f
            speech = if (speech == 0f) rms else speech * (rms / speech).pow(rate)
        }
    }

    /** Levels [samples] in place, from [start] to [end]. */
    fun process(samples: FloatArray, start: Int = 0, end: Int = samples.size): FloatArray {
        val begins = speech == 0f && hearsSomebody(samples, start, end)
        var from = start
        while (from < end) {
            val to = min(from + BLOCK, end)
            if (!begins) observe(samples, from, to)
            val step = (wanted - gain) * 0.5f / (to - from)
            for (i in from until to) {
                gain += step
                samples[i] = limit(samples[i] * gain)
            }
            from = to
        }
        return samples
    }

    /**
     * Until somebody has spoken, this listens ahead. Otherwise the first words of a quiet voice stay quiet, and the recognizer
     * misses them. It goes by the middle one of the louder parts, because a recording often begins with a bump, such as the tap on Record.
     */
    private fun hearsSomebody(samples: FloatArray, start: Int, end: Int): Boolean {
        val parts = (start until end step BLOCK).map { loudness(samples, it, min(it + BLOCK, end)) }.filter { it >= SILENCE }.sorted()
        if (parts.isEmpty()) return false
        noise = if (noise == 0f) parts.first() else min(noise, parts.first())
        val voice = parts.filter { it > noise * 2f }
        if (voice.isEmpty()) return false
        speech = voice[(voice.size - 1) / 2]
        gain = wanted
        return true
    }

    private fun loudness(samples: FloatArray, from: Int, to: Int): Float {
        var sum = 0f
        for (i in from until to) sum += samples[i] * samples[i]
        return sqrt(sum / (to - from))
    }

    /** Leaves normal levels untouched and bends peaks over 0.7 smoothly towards 1. */
    private fun limit(x: Float): Float {
        val size = abs(x)
        if (size <= 0.7f) return x
        val limited = 0.7f + 0.3f * tanh((size - 0.7f) / 0.3f)
        return if (x < 0) -limited else limited
    }
}

fun toDb(amplitude: Float): Float = 20f * log10(maxOf(amplitude, 1e-6f))

fun ShortArray.toFloats(count: Int = size) = FloatArray(count) { this[it] / 32768f }
fun FloatArray.toShorts() = ShortArray(size) { (this[it] * 32767f).toInt().coerceIn(-32768, 32767).toShort() }
