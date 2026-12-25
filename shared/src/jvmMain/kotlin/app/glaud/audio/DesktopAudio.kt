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

private val PCM_16K = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)

private fun ByteArray.toShorts(count: Int, out: ShortArray) {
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

/** Finds the capture helper built from `native/capture`, both in development and in the installed app. */
object CaptureHelper {
    val isWindows = System.getProperty("os.name").startsWith("Windows")
    val isMac = System.getProperty("os.name").startsWith("Mac")

    /** The folder with the programs that are packaged with the app. */
    val programs = File(System.getProperty("compose.application.resources.dir") ?: ".")

    private val file: File? = File(programs, if (isWindows) "glaud-capture.exe" else "glaud-capture").takeIf { it.exists() }

    val isAvailable: Boolean get() = file != null

    fun start(vararg arguments: String): Process? = file?.let {
        it.setExecutable(true)
        ProcessBuilder(it.path, *arguments).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }
}

/** What the computer is playing. Runs the helper and restarts it when the output device changes. */
class ComputerAudio(private val startHelper: () -> Process? = { CaptureHelper.start("system") }) : AutoCloseable {
    private val queue = FloatArray(SAMPLE_RATE * 20)
    private var head = 0
    private var size = 0
    private var mixed = 0
    private var leftOver = Int.MAX_VALUE
    private var delayed = false
    @Volatile private var closed = false
    @Volatile private var process: Process? = null

    /** False until something other than silence arrives. A Mac without the permission sends silence instead of an error. */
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
            try {
                BufferedInputStream(current.inputStream, 1 shl 16).use(::receive)
            } catch (_: IOException) {
                // The helper stopped mid-read. Its exit code says why.
            }
            // Keeps trying whatever went wrong, but right away only when the output device changed.
            if (!closed) Thread.sleep(if (current.waitFor() == DEVICE_CHANGED) 300 else 5_000)
        }
    }

    private fun receive(input: InputStream) {
        val header = generateSequence { input.read().takeIf { it >= 0 && it != '\n'.code } }.joinToString("") { it.toChar().toString() }
        val (_, rate, channels) = header.trim().split(" ").takeIf { it.size == 3 } ?: return
        val resampler = Resampler(rate.toInt(), channels.toInt())
        val frame = channels.toInt() * 4
        val bytes = ByteArray(frame * rate.toInt() / 50)
        while (true) {
            val n = input.readNBytes(bytes, 0, bytes.size)
            if (n < frame) return
            val floats = FloatArray(n / frame * channels.toInt())
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
            add(resampler.process(floats))
        }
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

/** Stops the computer from falling asleep until closed. */
fun keepAwake(): AutoCloseable {
    val process = runCatching {
        if (CaptureHelper.isMac) ProcessBuilder("caffeinate", "-i", "-w", ProcessHandle.current().pid().toString()).start()
        else CaptureHelper.start("awake")
    }.getOrNull()
    return AutoCloseable { process?.destroy() }
}

/**
 * Starts Glaud again if it dies while [marker] exists. Does nothing in development, where there is no program to start.
 */
fun guardAgainstCrashes(marker: File): AutoCloseable {
    val launcher = System.getProperty("jpackage.app-path")
    val process = launcher?.let {
        // Without -n, macOS may still think that Glaud is running and refuse to open it. With -g, it stays out of the way.
        val command = if (CaptureHelper.isMac) arrayOf("open", "-n", "-g", it.substringBefore(".app/") + ".app") else arrayOf(it)
        runCatching { CaptureHelper.start("guard", marker.path, *command) }.getOrNull()
    }
    return AutoCloseable { process?.destroy() }
}

class SpeakerSink : PcmSink {
    private val line = AudioSystem.getSourceDataLine(PCM_16K).apply {
        open(PCM_16K, SAMPLE_RATE / 2)
        start()
    }

    override fun write(samples: ShortArray) {
        val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(samples) }.array()
        line.write(bytes, 0, bytes.size)
    }

    override fun close() = line.close()
}

/**
 * Converts an existing audio file into [target]. WAV and AIFF work out of the box, and a Mac reads M4A and MP3 as well.
 * Everything else needs ffmpeg.
 */
fun importAudioFile(source: File, target: File) {
    if (importWithJava(source, target) || (CaptureHelper.isMac && importWithMac(source, target))) return
    // Apps that are not opened from a terminal do not look where Homebrew keeps its programs.
    val ffmpeg = listOf("/opt/homebrew/bin/ffmpeg", "/usr/local/bin/ffmpeg").firstOrNull { CaptureHelper.isMac && File(it).canExecute() } ?: "ffmpeg"
    val process = try {
        ProcessBuilder(ffmpeg, "-v", "error", "-nostdin", "-i", source.path, "-f", "s16le", "-ac", "1", "-ar", "$SAMPLE_RATE", "-")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
    } catch (e: IOException) {
        throw IllegalStateException("Install ffmpeg to import .${source.extension} files, or convert the file to WAV first", e)
    }
    process.inputStream.use { writePcm(it, SAMPLE_RATE, 1, target) }
    check(process.waitFor() == 0) { "${source.name} is not an audio file" }
}

private fun importWithJava(source: File, target: File): Boolean {
    val stream = runCatching { AudioSystem.getAudioInputStream(source) }.getOrNull() ?: return false
    stream.use {
        // Java's own converter only handles bit depth here. Resampler does the rate and channels.
        val format = AudioFormat(stream.format.sampleRate, 16, stream.format.channels, true, false)
        AudioSystem.getAudioInputStream(format, stream).use { writePcm(it, format.sampleRate.toInt(), format.channels, target) }
    }
    return true
}

/** Uses the converter that every Mac has. Without `--mix`, it throws away the right side of stereo files. */
internal fun importWithMac(source: File, target: File): Boolean {
    val wav = File.createTempFile("glaud", ".wav")
    try {
        val process = ProcessBuilder("afconvert", "-f", "WAVE", "-d", "LEI16@$SAMPLE_RATE", "-c", "1", "--mix", source.path, wav.path)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        return process.waitFor() == 0 && importWithJava(wav, target)
    } catch (_: IOException) {
        return false
    } finally {
        wav.delete()
    }
}

private fun writePcm(input: InputStream, rate: Int, channels: Int, target: File) {
    val resampler = Resampler(rate, channels)
    val bytes = ByteArray(rate / 5 * channels * 2)
    OggOpusWriter(target).use { writer ->
        while (true) {
            val n = input.readNBytes(bytes, 0, bytes.size)
            if (n <= 0) break
            val samples = ShortArray(n / 2).also { bytes.toShorts(n / 2, it) }
            writer.write(resampler.process(samples.toFloats()).toShorts())
        }
    }
}

/**
 * Converts a recording to WAV files in [folder], which every chat app can open. Chat apps take files of up to 100 MB,
 * so long recordings become several.
 */
fun exportWav(source: File, folder: File, name: String, onProgress: (Float) -> Unit = {}): List<File> {
    val parts = ArrayList<File>()
    val length = OggOpusReader.durationMs(source).coerceAtLeast(1)
    val total = (length + WAV_PART_MS - 1) / WAV_PART_MS
    var written = 0L
    OggOpusReader(source).use { reader ->
        var part: WavFile? = null
        try {
            while (true) {
                val block = reader.read() ?: break
                val current = part ?: File(folder, if (total > 1) "$name, part ${parts.size + 1} of $total.wav" else "$name.wav")
                    .also(parts::add).let(::WavFile).also { part = it }
                current.write(block)
                written += block.size
                onProgress((written * 1000f / SAMPLE_RATE / length).coerceAtMost(1f))
                if (current.samples >= WAV_PART_MS / 1000 * SAMPLE_RATE) {
                    current.close()
                    part = null
                }
            }
        } finally {
            part?.close()
        }
    }
    return parts
}

private const val WAV_PART_MS = 50 * 60_000L // 96 MB

private class WavFile(file: File) : AutoCloseable {
    private val out = RandomAccessFile(file, "rw").apply { setLength(0); seek(HEADER) }
    private val buffer = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
    var samples = 0L
        private set

    fun write(block: ShortArray) {
        for (sample in block) {
            if (!buffer.hasRemaining()) flush()
            buffer.putShort(sample)
        }
        samples += block.size
    }

    private fun flush() {
        out.write(buffer.array(), 0, buffer.position())
        buffer.clear()
    }

    override fun close() {
        flush()
        val size = (samples * 2).toInt()
        val header = ByteBuffer.allocate(HEADER.toInt()).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".encodeToByteArray()).putInt(size + 36).put("WAVEfmt ".encodeToByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16).put("data".encodeToByteArray()).putInt(size)
        out.seek(0)
        out.write(header.array())
        out.close()
    }

    private companion object {
        const val HEADER = 44L
    }
}
