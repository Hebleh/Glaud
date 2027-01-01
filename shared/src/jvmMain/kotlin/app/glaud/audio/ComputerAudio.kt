package app.glaud.audio

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * What the computer is playing. Runs the helper and restarts it when the output device changes.
 *
 * A Mac sends silence while Glaud may not listen, and on rare occasions also when it may, without an error. So if nothing
 * else has come after [deadAfterMs], the helper is started again, in case only that brings the sound.
 */
class ComputerAudio(
    private val deadAfterMs: Long = if (CaptureHelper.isMac) 30_000 else Long.MAX_VALUE,
    private val startHelper: () -> Process? = { CaptureHelper.start("system") },
) : AutoCloseable {
    private val queue = FloatArray(SAMPLE_RATE * 20)
    private var head = 0
    private var size = 0
    private var mixed = 0
    private var leftOver = Int.MAX_VALUE
    private var delayed = false
    @Volatile private var closed = false
    @Volatile private var process: Process? = null

    /** False until something other than silence arrives. */
    @Volatile var heard = false
        private set

    init {
        Thread(::run, "glaud-computer-audio").apply { isDaemon = true }.start()
    }

    private fun run() {
        while (!closed) {
            heard = false
            val current = runCatching { startHelper() }.getOrNull()
            if (current == null) {
                Thread.sleep(5_000)
                continue
            }
            process = current
            if (closed) current.destroy()
            val dead = try {
                BufferedInputStream(current.inputStream, 1 shl 16).use(::receive)
            } catch (_: IOException) {
                false // The helper stopped mid-read. Its exit code says why.
            }
            if (dead) current.destroy()
            // Keeps trying whatever went wrong, but right away only when there may be something new to hear.
            if (!closed) Thread.sleep(if (current.waitFor() == DEVICE_CHANGED || dead) 300 else 5_000)
        }
    }

    /** Until the helper ends. Returns true if it only ever sent silence. */
    private fun receive(input: InputStream): Boolean {
        val header = generateSequence { input.read().takeIf { it >= 0 && it != '\n'.code } }.joinToString("") { it.toChar().toString() }
        val (_, rate, channels) = header.trim().split(" ").takeIf { it.size == 3 } ?: return false
        val resampler = Resampler(rate.toInt(), channels.toInt())
        val frame = channels.toInt() * 4
        val bytes = ByteArray(frame * rate.toInt() / 50)
        var received = 0L
        while (heard || received * 1000 / SAMPLE_RATE < deadAfterMs) {
            val n = input.readNBytes(bytes, 0, bytes.size)
            if (n < frame) return false
            val floats = FloatArray(n / frame * channels.toInt())
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
            received += resampler.process(floats).also(::add).size
        }
        return true
    }

    @Synchronized
    private fun add(samples: FloatArray) {
        if (samples.any { abs(it) > QUIET }) heard = true
        for (sample in samples) {
            queue[(head + size) % queue.size] = sample
            if (size < queue.size) size++ else head = (head + 1) % queue.size
        }
    }

    /** Adds up to [count] samples onto [target]. The computer sends nothing while it is silent, so there may be fewer. */
    @Synchronized
    fun mixInto(target: ShortArray, count: Int) {
        while (delayed && size > 2 * count && (0 until count).all { abs(queue[(head + it) % queue.size]) < QUIET }) drop(count)
        val n = minOf(count, size)
        for (i in 0 until n) {
            val sum = target[i] + queue[(head + i) % queue.size] * 32767f
            target[i] = sum.toInt().coerceIn(-32768, 32767).toShort()
        }
        drop(n)
        noticeDelay(count)
    }

    /**
     * Sound piles up here whenever the computer is busy, and is used up again right after. What is left over all the time
     * is a delay, for example because the microphone was gone for a while. It is made up for during the next pause, so
     * that nobody is cut off.
     */
    private fun noticeDelay(count: Int) {
        leftOver = minOf(leftOver, size)
        mixed += count
        if (mixed < SAMPLE_RATE * 5) return
        delayed = leftOver > SAMPLE_RATE / 5
        leftOver = Int.MAX_VALUE
        mixed = 0
    }

    private fun drop(count: Int) {
        head = (head + count) % queue.size
        size -= count
    }

    override fun close() {
        closed = true
        process?.destroy()
    }

    private companion object {
        const val DEVICE_CHANGED = 3
        const val QUIET = 0.001f // -60 dB
    }
}

/** The microphone and the computer's own sound together, which is both sides of a call. Goes on without a microphone. */
class MixedSource(private val microphone: PcmSource, private val computer: ComputerAudio) : PcmSource {
    private var lastHeard = System.nanoTime()
    private var standIn: SilentSource? = null

    override val computerHeard get() = computer.heard
    override val microphoneName get() = microphone.microphoneName.takeIf { standIn == null }

    override fun read(buffer: ShortArray): Int {
        var count = microphone.read(buffer)
        if (count > 0) {
            lastHeard = System.nanoTime()
            standIn = null
        } else if (count == 0 && System.nanoTime() - lastHeard > TimeUnit.SECONDS.toNanos(1)) {
            count = (standIn ?: SilentSource().also { standIn = it }).read(buffer)
        }
        if (count > 0) computer.mixInto(buffer, count)
        return count
    }

    override fun close() {
        microphone.close()
        computer.close()
    }
}

/** For testing the whole app without listening in on anyone. */
private val fakeMicrophone = System.getProperty("glaud.fakeMicrophone") != null

fun openDesktopSource(withComputerAudio: Boolean, forClass: Boolean): PcmSource {
    if (fakeMicrophone) return if (withComputerAudio) MixedSource(SilentSource(), ComputerAudio { null }) else SilentSource()
    val computerAudio = withComputerAudio && CaptureHelper.isAvailable
    val microphone = MicrophoneSource(forClass = forClass)
    if (!microphone.isConnected && !computerAudio) throw IllegalStateException("No microphone found")
    return if (computerAudio) MixedSource(microphone, ComputerAudio()) else microphone
}
