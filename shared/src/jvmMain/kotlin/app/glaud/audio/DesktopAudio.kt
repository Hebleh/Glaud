package app.glaud.audio

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine

private val PCM_16K = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)

private fun ByteArray.toShorts(count: Int, out: ShortArray) {
    ByteBuffer.wrap(this, 0, count * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out, 0, count)
}

/**
 * The default microphone. If it is unplugged, switches to whichever one the system picks next. Returns 0 now and then
 * while there is none.
 */
class MicrophoneSource : PcmSource {
    private var line: TargetDataLine? = open()
    private val bytes = ByteArray(SAMPLE_RATE / 5)
    private var lastAudio = System.nanoTime()
    @Volatile private var closed = false

    private fun open(): TargetDataLine? = try {
        AudioSystem.getTargetDataLine(PCM_16K).apply {
            open(PCM_16K, SAMPLE_RATE * 2 * 2) // two seconds of slack for when the computer is busy
            start()
        }
    } catch (_: LineUnavailableException) {
        null
    } catch (_: IllegalArgumentException) { // there is no microphone at all
        null
    }

    val isConnected: Boolean get() = line != null

    override fun read(buffer: ShortArray): Int {
        if (closed) return -1
        val read = line?.read(bytes, 0, minOf(bytes.size, buffer.size * 2)) ?: 0
        if (read > 0) {
            lastAudio = System.nanoTime()
            bytes.toShorts(read / 2, buffer)
            return read / 2
        }
        Thread.sleep(100)
        if (System.nanoTime() - lastAudio > TimeUnit.SECONDS.toNanos(2)) {
            line?.close()
            line = open()
            lastAudio = System.nanoTime()
        }
        return 0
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

    /** A program packaged with the app. */
    fun packaged(name: String): File? = System.getProperty("compose.application.resources.dir")
        ?.let { File(it, if (isWindows) "$name.exe" else name) }
        ?.takeIf { it.exists() }

    private val file: File? = packaged("glaud-capture")

    val isAvailable: Boolean get() = file != null

    fun start(vararg arguments: String): Process? = file?.let {
        it.setExecutable(true)
        ProcessBuilder(it.path, *arguments).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }
}

/** What the computer is playing. Runs the helper and restarts it when the output device changes. */
class ComputerAudio(private val startHelper: () -> Process? = { CaptureHelper.start("system") }) : AutoCloseable {
    private val queue = FloatArray(SAMPLE_RATE * 2)
    private var head = 0
    private var size = 0
    @Volatile private var closed = false
    @Volatile private var process: Process? = null

    init {
        Thread(::run, "glaud-computer-audio").apply { isDaemon = true }.start()
    }

    private fun run() {
        while (!closed) {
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
        for (sample in samples) {
            queue[(head + size) % queue.size] = sample
            if (size < queue.size) size++ else head = (head + 1) % queue.size
        }
    }

    /** Adds up to [count] samples onto [target]. The computer sends nothing while it is silent, so there may be fewer. */
    @Synchronized
    fun mixInto(target: ShortArray, count: Int) {
        // The two devices run on slightly different clocks. Skip ahead if this one has built up a delay.
        if (size > SAMPLE_RATE) drop(size - SAMPLE_RATE / 5)
        val n = minOf(count, size)
        for (i in 0 until n) {
            val mixed = target[i] + queue[(head + i) % queue.size] * 32767f
            target[i] = mixed.toInt().coerceIn(-32768, 32767).toShort()
        }
        drop(n)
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
    }
}

/** The microphone and the computer's own sound together, which is both sides of a call. Goes on without a microphone. */
class MixedSource(private val microphone: PcmSource, private val computer: ComputerAudio) : PcmSource {
    private var lastHeard = System.nanoTime()
    private var standIn: SilentSource? = null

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

fun openDesktopSource(withComputerAudio: Boolean): PcmSource {
    if (fakeMicrophone) return SilentSource()
    val computerAudio = withComputerAudio && CaptureHelper.isAvailable
    val microphone = MicrophoneSource()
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
        val command = if (CaptureHelper.isMac) arrayOf("open", it.substringBefore(".app/") + ".app") else arrayOf(it)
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

/** Converts an existing audio file into [target]. WAV and AIFF work out of the box, everything else needs ffmpeg. */
fun importAudioFile(source: File, target: File) {
    val direct = runCatching { AudioSystem.getAudioInputStream(source) }.getOrNull()
    if (direct != null) {
        direct.use { stream ->
            // Java's own converter only handles bit depth here. Resampler does the rate and channels.
            val format = AudioFormat(stream.format.sampleRate, 16, stream.format.channels, true, false)
            AudioSystem.getAudioInputStream(format, stream).use { writePcm(it, format.sampleRate.toInt(), format.channels, target) }
        }
        return
    }
    val process = try {
        ProcessBuilder("ffmpeg", "-v", "error", "-nostdin", "-i", source.path, "-f", "s16le", "-ac", "1", "-ar", "$SAMPLE_RATE", "-")
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
    } catch (e: IOException) {
        throw IllegalStateException("Install ffmpeg to import .${source.extension} files, or convert the file to WAV first", e)
    }
    process.inputStream.use { writePcm(it, SAMPLE_RATE, 1, target) }
    check(process.waitFor() == 0) { "${source.name} is not an audio file" }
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
