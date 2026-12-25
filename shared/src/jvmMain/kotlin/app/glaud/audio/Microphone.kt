package app.glaud.audio

import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.PcmSource
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlin.math.abs

internal val PCM_16K = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)

internal fun ByteArray.toShorts(count: Int, out: ShortArray) {
    ByteBuffer.wrap(this, 0, count * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out, 0, count)
}

/** Opens the microphone called [name], or the one that is chosen in the system's settings. */
private fun openMicrophone(name: String?): TargetDataLine {
    val line = if (name == null) {
        AudioSystem.getTargetDataLine(PCM_16K)
    } else {
        val wanted = DataLine.Info(TargetDataLine::class.java, PCM_16K)
        val device = AudioSystem.getMixerInfo().find { it.name == name && AudioSystem.getMixer(it).isLineSupported(wanted) }
        AudioSystem.getTargetDataLine(PCM_16K, device ?: throw LineUnavailableException("$name is gone"))
    }
    // Slack for when the computer is busy. A Mac also slows down apps whose window is hidden, sometimes for seconds.
    val seconds = if (CaptureHelper.isMac) 20 else 2
    return line.apply { open(PCM_16K, SAMPLE_RATE * 2 * seconds) }
}

/**
 * The microphone that is chosen in the system's settings, or a better one [forClass]. If it is unplugged, switches to
 * whichever one the system picks next. Returns 0 while there is nothing new.
 *
 * A Mac sends zeros while Glaud may not listen or the lid is closed. Real microphones always have some noise, so after
 * [deadAfterMs] of nothing but zeros it is opened again, in case only that brings the sound back.
 */
internal class MicrophoneSource(
    private val deadAfterMs: Long = if (CaptureHelper.isMac) 10_000 else Long.MAX_VALUE,
    private val forClass: Boolean = false,
    private val listMicrophones: () -> List<MacMicrophone> = { if (CaptureHelper.isMac) macMicrophones() else emptyList() },
    private val openLine: (name: String?) -> TargetDataLine = ::openMicrophone,
) : PcmSource {
    @Volatile override var microphoneName: String? = null
        private set
    private var line: TargetDataLine? = open()
    private val bytes = ByteArray(SAMPLE_RATE / 5)
    private var lastAudio = System.nanoTime()
    private var zeros = 0L
    @Volatile private var closed = false

    private fun open(): TargetDataLine? {
        if (forClass) {
            val microphones = listMicrophones()
            val better = microphones.betterForClass()
            val line = better?.let { tryToOpen(it.name) }
            microphoneName = if (line != null) better.name else microphones.find { it.isChosen }?.name
            if (line != null) return line
        } else {
            // Only for showing it, so the sound does not wait for this.
            thread(isDaemon = true, name = "glaud-microphone-name") { microphoneName = listMicrophones().find { it.isChosen }?.name }
        }
        return tryToOpen(null)
    }

    private fun tryToOpen(name: String?): TargetDataLine? = try {
        openLine(name).apply { start() }
    } catch (_: LineUnavailableException) {
        null
    } catch (_: IllegalArgumentException) { // there is no microphone at all
        null
    }

    val isConnected: Boolean get() = line != null

    override fun read(buffer: ShortArray): Int {
        if (closed) return -1
        val wanted = minOf(bytes.size, buffer.size * 2)
        // Asks first, because Java's own waiting looks only twice a second, and never ends once the microphone is gone.
        val read = line?.let { if (it.available() >= wanted) it.read(bytes, 0, wanted) else 0 } ?: 0
        if (read > 0) {
            bytes.toShorts(read / 2, buffer)
            zeros = if ((0 until read).all { bytes[it] == 0.toByte() }) zeros + read / 2 else 0
            if (zeros * 1000 / SAMPLE_RATE >= deadAfterMs) reopen()
            lastAudio = System.nanoTime()
            return read / 2
        }
        Thread.sleep(20)
        if (System.nanoTime() - lastAudio > TimeUnit.SECONDS.toNanos(2)) reopen()
        return 0
    }

    private fun reopen() {
        line?.close()
        line = open()
        lastAudio = System.nanoTime()
        zeros = 0
    }

    override fun close() {
        closed = true
        line?.close()
    }
}

/** Keeps time when there is no microphone, so the computer's own sound can still be recorded. */
class SilentSource : PcmSource {
    private val started = System.nanoTime()
    private var served = 0L

    override fun read(buffer: ShortArray): Int {
        served += buffer.size
        val due = started + served * 1_000_000_000 / SAMPLE_RATE
        TimeUnit.NANOSECONDS.sleep(maxOf(0, due - System.nanoTime()))
        buffer.fill(0)
        return buffer.size
    }

    override fun close() = Unit
}

