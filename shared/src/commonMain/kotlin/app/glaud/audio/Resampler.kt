package app.glaud.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/** Converts interleaved audio of any rate and channel count to 16 kHz mono, block by block. */
class Resampler(inputRate: Int, private val channels: Int) {
    private val step = inputRate.toDouble() / SAMPLE_RATE
    private val cutoff = min(1.0, 1 / step) * 0.94 // just under the lower of the two rates, so nothing folds back
    private val reach = (ZERO_CROSSINGS / cutoff).toInt() + 1
    private var pending = FloatArray(reach) // starts with silence, so output lines up with input
    private var position = reach.toDouble()
    private val passThrough = inputRate == SAMPLE_RATE

    fun process(input: FloatArray, count: Int = input.size): FloatArray {
        val mono = FloatArray(count / channels) { frame ->
            var sum = 0f
            for (c in 0 until channels) sum += input[frame * channels + c]
            sum / channels
        }
        if (passThrough) return mono
        val buffer = pending + mono
        val available = buffer.size - reach
        val out = FloatArray(maxOf(0, ((available - position) / step).toInt() + 2))
        var written = 0
        while (position < available) {
            out[written++] = sampleAt(buffer, position)
            position += step
        }
        val keepFrom = (floor(position).toInt() - reach).coerceIn(0, buffer.size)
        pending = buffer.copyOfRange(keepFrom, buffer.size)
        position -= keepFrom
        return out.copyOf(written)
    }

    /** Windowed-sinc interpolation around a fractional [at]. */
    private fun sampleAt(buffer: FloatArray, at: Double): Float {
        val center = floor(at).toInt()
        var sum = 0.0
        for (i in maxOf(0, center - reach + 1)..minOf(buffer.lastIndex, center + reach)) {
            val x = i - at
            if (abs(x) >= reach) continue
            val angle = PI * x * cutoff
            val sinc = if (abs(angle) < 1e-9) 1.0 else sin(angle) / angle
            sum += buffer[i] * sinc * cutoff * (0.5 + 0.5 * cos(PI * x / reach))
        }
        return sum.toFloat()
    }

    private companion object {
        const val ZERO_CROSSINGS = 12
    }
}
