package app.glaud.audio

import app.glaud.audio.SAMPLE_RATE
import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * Writes a standard `.opus` file, about 14 MB per hour. Each second is a self-contained page that is
 * handed to the OS as soon as it is full, so if the app is killed the file still plays up to that point.
 *
 * If the disk is full, [write] throws after taking the samples. Do not send them again: they are kept in memory and
 * saved by the next call that works.
 */
class OggOpusWriter private constructor(private val output: RandomAccessFile, resume: Resume?) : Closeable {
    private class Resume(val end: Long, val serial: Int, val sequence: Int, val granule: Long)

    private var encoder = newEncoder()
    private val preSkip = encoder.lookahead * GRANULE_PER_SAMPLE
    private val serial = resume?.serial ?: System.nanoTime().toInt()
    private val frame = ShortArray(FRAME_SAMPLES)
    private var frameFill = 0
    private val encoded = ByteArray(1500)
    private val packets = ArrayList<ByteArray>()
    private var lacingBytes = 0
    private var sequence = resume?.sequence ?: 0
    private var encodedSamples = (resume?.granule ?: 0) / GRANULE_PER_SAMPLE
    private val unsaved = ArrayDeque<ByteArray>()
    private var savedBytes = resume?.end ?: 0
    private var finished = false
    private var closed = false

    /** Length of the recording so far, not counting encoder padding. */
    var samplesWritten = (encodedSamples - preSkip / GRANULE_PER_SAMPLE).coerceAtLeast(0)
        private set

    constructor(file: File) : this(RandomAccessFile(file, "rw").apply { setLength(0) }, null)

    init {
        if (resume == null) {
            val head = OPUS_HEAD.encodeToByteArray() + byteArrayOf(1, 1) + le16(preSkip) + le32(SAMPLE_RATE) + le16(0) + 0
            unsaved += buildPage(listOf(head), granule = 0, flags = FLAG_FIRST, serial, sequence++)
            val vendor = "Glaud".encodeToByteArray()
            unsaved += buildPage(listOf("OpusTags".encodeToByteArray() + le32(vendor.size) + vendor + le32(0)), granule = 0, flags = 0, serial, sequence++)
        }
        try {
            save()
        } catch (_: IOException) {
            // Kept in memory. The first write that works saves it.
        }
    }

    fun write(samples: ShortArray, count: Int = samples.size) {
        var offset = 0
        while (offset < count) {
            val n = minOf(FRAME_SAMPLES - frameFill, count - offset)
            samples.copyInto(frame, frameFill, offset, offset + n)
            frameFill += n
            offset += n
            if (frameFill == FRAME_SAMPLES) encodeFrame()
        }
        samplesWritten += count
        save()
    }

    /** Forces everything saved so far onto the storage itself, so that it also survives a dead battery. */
    fun sync() = output.fd.sync()

    private fun encodeFrame() {
        val packet = try {
            encoder.encode(frame, 0, FRAME_SAMPLES, encoded, 0, encoded.size).let { encoded.copyOf(it) }
        } catch (_: Exception) { // never seen, but a bug in the encoder must cost 20 ms and not the lecture
            encoder = newEncoder()
            SILENT_PACKET
        }
        val lacing = packet.size / 255 + 1
        if (lacingBytes + lacing > 255) queuePage(flags = 0)
        packets += packet
        lacingBytes += lacing
        frameFill = 0
        encodedSamples += FRAME_SAMPLES
        if (packets.size == FRAMES_PER_PAGE) queuePage(flags = 0)
    }

    private fun queuePage(flags: Int, granule: Long = encodedSamples * GRANULE_PER_SAMPLE) {
        unsaved += buildPage(packets, granule, flags, serial, sequence++)
        packets.clear()
        lacingBytes = 0
    }

    /** Always starts right after the last complete page, so a half-written one is replaced and not left in the middle. */
    private fun save() {
        while (unsaved.isNotEmpty()) {
            val page = unsaved.first()
            output.seek(savedBytes)
            output.write(page)
            savedBytes += page.size
            unsaved.removeFirst()
        }
    }

    /** Completes the file. If that fails it can be called again, and [abandon] gives up without losing what is saved. */
    override fun close() {
        if (closed) return
        if (!finished) {
            // The decoder drops the first preSkip samples, so pad the end by the same amount or the last words are cut.
            val end = samplesWritten * GRANULE_PER_SAMPLE + preSkip
            while (encodedSamples * GRANULE_PER_SAMPLE < end || frameFill > 0) {
                frame.fill(0, frameFill)
                encodeFrame()
            }
            queuePage(FLAG_LAST, granule = end)
            finished = true
        }
        save()
        output.setLength(savedBytes)
        sync()
        abandon()
    }

    fun abandon() {
        closed = true
        output.close()
    }

    companion object {
        /** For tests that make the storage fail. */
        internal fun over(output: RandomAccessFile) = OggOpusWriter(output, null)

        /** An Opus packet that decodes to 20 ms of silence. */
        private val SILENT_PACKET = byteArrayOf(0xB8.toByte(), 0xFF.toByte(), 0xFE.toByte())

        private fun newEncoder() = OpusEncoder(SAMPLE_RATE, 1, OpusApplication.OPUS_APPLICATION_AUDIO).apply {
            bitrate = BITRATE
            complexity = 5
        }

        /** Continues a recording that was interrupted or stopped by accident. Starts afresh if [file] holds no audio. */
        fun append(file: File): OggOpusWriter {
            var end = 0L
            var last: Page? = null
            var pages = 0
            if (file.exists()) {
                file.inputStream().use { input ->
                    val reader = PageReader(input)
                    while (true) {
                        last = reader.next() ?: break
                        end = reader.position
                        pages++
                    }
                }
            }
            val page = last
            if (page == null || pages < 2) return OggOpusWriter(file)
            val output = RandomAccessFile(file, "rw")
            // A closed file ends with a page marked as the last one. Rewrite it as an ordinary page.
            val granule = if (page.isLast) maxOf(page.granule, page.startGranule + page.packets.size * FRAME_SAMPLES * GRANULE_PER_SAMPLE) else page.granule
            if (page.isLast) {
                output.seek(end - page.size)
                output.write(buildPage(page.packets, granule, flags = 0, page.serial, page.sequence))
            }
            output.setLength(end)
            return OggOpusWriter(output, Resume(end, page.serial, page.sequence + 1, granule))
        }
    }
}

