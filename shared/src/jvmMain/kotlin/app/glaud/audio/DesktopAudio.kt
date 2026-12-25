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
