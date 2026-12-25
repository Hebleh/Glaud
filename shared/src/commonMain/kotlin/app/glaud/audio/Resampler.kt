package app.glaud.audio

import app.glaud.audio.SAMPLE_RATE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Converts interleaved audio of any rate and channel count to 16 kHz mono, block by block. */
class Resampler(inputRate: Int, private val channels: Int) {
    private val cutoff = min(1.0, SAMPLE_RATE.toDouble() / inputRate) * 0.94 // just under the lower of the two rates, so nothing folds back
    private val reach = (ZERO_CROSSINGS / cutoff).toInt() + 1

    // An output sample falls on an input sample or on one of a few places between two of them, always the same ones.
    private val places = SAMPLE_RATE / gcd(inputRate, SAMPLE_RATE)
    private val step = inputRate / gcd(inputRate, SAMPLE_RATE) // from one output sample to the next, counted in places
    private val weights = arrayOfNulls<DoubleArray>(places)

    private var pending = FloatArray(reach) // starts with silence, so output lines up with input
    private var index = reach
    private var place = 0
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
        val out = FloatArray(maxOf(0L, (available - index).toLong() * places / step + 2).toInt())
        var written = 0
        while (index < available) {
            out[written++] = sampleAt(buffer)
            place += step
            index += place / places
            place %= places
        }
        val keepFrom = (index - reach).coerceIn(0, buffer.size)
        pending = buffer.copyOfRange(keepFrom, buffer.size)
        index -= keepFrom
        return out.copyOf(written)
    }

    private fun sampleAt(buffer: FloatArray): Float {
        val weights = weights[place] ?: weightsAt(place.toDouble() / places).also { weights[place] = it }
        val first = index - reach + 1
        var sum = 0.0
        for (i in weights.indices) sum += buffer[first + i] * weights[i]
        return sum.toFloat()
    }

    /** For windowed-sinc interpolation [between] two samples. Worked out once and kept, because this is far slower than using it. */
    private fun weightsAt(between: Double) = DoubleArray(2 * reach) { i ->
        val x = i - reach + 1 - between
        val angle = PI * x * cutoff
        val sinc = if (abs(angle) < 1e-9) 1.0 else sin(angle) / angle
        sinc * cutoff * (0.5 + 0.5 * cos(PI * x / reach))
    }

    private companion object {
        const val ZERO_CROSSINGS = 12

        tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}
