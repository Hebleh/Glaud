package app.glaud.audio

import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile

/** Everything in Glaud records, stores and transcribes 16 kHz mono, which is what the speech model expects. */
const val SAMPLE_RATE = 16_000

private const val FRAME_SAMPLES = SAMPLE_RATE / 50 // 20 ms
private const val FRAMES_PER_PAGE = 50 // 1 second
private const val GRANULE_PER_SAMPLE = 48_000 / SAMPLE_RATE // Ogg Opus always counts in 48 kHz units
private const val BITRATE = 32_000
private const val FLAG_FIRST = 2
private const val FLAG_LAST = 4

/**
 * Writes a standard `.opus` file, about 14 MB per hour. Each second is a self-contained page that is
 * handed to the OS as soon as it is full, so if the app is killed the file still plays up to that point.
 */
class OggOpusWriter(file: File) : Closeable {
    private val output = FileOutputStream(file)
    private val encoder = OpusEncoder(SAMPLE_RATE, 1, OpusApplication.OPUS_APPLICATION_AUDIO).apply {
        bitrate = BITRATE
        complexity = 5
    }
    private val preSkip = encoder.lookahead * GRANULE_PER_SAMPLE
    private val serial = System.nanoTime().toInt()
    private val frame = ShortArray(FRAME_SAMPLES)
    private var frameFill = 0
    private val encoded = ByteArray(1500)
    private val packets = ArrayList<ByteArray>()
    private var sequence = 0
    private var encodedSamples = 0L
    private var closed = false

    /** Audio accepted so far, not counting encoder padding. */
    var samplesWritten = 0L
        private set

    init {
        val head = "OpusHead".encodeToByteArray() + byteArrayOf(1, 1) + le16(preSkip) + le32(SAMPLE_RATE) + le16(0) + 0
        writePage(listOf(head), granule = 0, flags = FLAG_FIRST)
        val vendor = "Glaud".encodeToByteArray()
        writePage(listOf("OpusTags".encodeToByteArray() + le32(vendor.size) + vendor + le32(0)), granule = 0, flags = 0)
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
    }

    private fun encodeFrame() {
        val size = encoder.encode(frame, 0, FRAME_SAMPLES, encoded, 0, encoded.size)
        packets += encoded.copyOf(size)
        frameFill = 0
        encodedSamples += FRAME_SAMPLES
        if (packets.size == FRAMES_PER_PAGE) flushPage(flags = 0)
    }

    private fun flushPage(flags: Int, granule: Long = encodedSamples * GRANULE_PER_SAMPLE) {
        writePage(packets, granule, flags)
        packets.clear()
    }

    override fun close() {
        if (closed) return
        closed = true
        output.use {
            // The decoder drops the first preSkip samples, so pad the end by the same amount or the last words are cut.
            val end = samplesWritten * GRANULE_PER_SAMPLE + preSkip
            while (encodedSamples * GRANULE_PER_SAMPLE < end || frameFill > 0) {
                frame.fill(0, frameFill)
                encodeFrame()
            }
            flushPage(FLAG_LAST, granule = end)
            it.fd.sync()
        }
    }

    private fun writePage(packets: List<ByteArray>, granule: Long, flags: Int) {
        val lacing = ArrayList<Byte>()
        for (packet in packets) {
            repeat(packet.size / 255) { lacing += 255.toByte() }
            lacing += (packet.size % 255).toByte()
        }
        check(lacing.size <= 255) { "Ogg page overflow" }
        val header = "OggS".encodeToByteArray() + byteArrayOf(0, flags.toByte()) + le64(granule) + le32(serial) +
            le32(sequence++) + le32(0) + lacing.size.toByte() + lacing.toByteArray()
        val page = packets.fold(header) { all, packet -> all + packet }
        le32(oggCrc(page)).copyInto(page, CRC_OFFSET)
        output.write(page)
    }
}

/** Streams a recording back as 16 kHz samples. A file cut off mid-write simply ends early. */
class OggOpusReader(file: File, startMs: Long = 0) : Closeable {
    private val input: InputStream
    private val decoder = OpusDecoder(SAMPLE_RATE, 1)
    private val packets = ArrayDeque<ByteArray>()
    private val decoded = ShortArray(SAMPLE_RATE * 120 / 1000) // the longest Opus packet is 120 ms
    private var toSkip = 0L
    private var remaining = Long.MAX_VALUE

    init {
        val stream = BufferedInputStream(file.inputStream(), 1 shl 16)
        input = stream
        try {
            val head = readPage(stream)?.packets?.firstOrNull()
            require(head != null && head.size >= 19 && head.decodeToString(0, 8) == "OpusHead") { "Not an Opus recording: ${file.name}" }
            require(head[9].toInt() == 1) { "Only mono recordings are supported" }
            readPage(stream) // tags
            val preSkip = ((head[10].toInt() and 0xFF) or ((head[11].toInt() and 0xFF) shl 8)) / GRANULE_PER_SAMPLE
            toSkip = preSkip + startMs * SAMPLE_RATE / 1000
            // Skip whole pages without decoding them, but keep one second of lead-in so the decoder settles.
            var position = 0L
            while (true) {
                val page = readPage(stream) ?: break
                val pageEnd = page.granule / GRANULE_PER_SAMPLE
                if (!page.isLast && pageEnd + SAMPLE_RATE < toSkip) {
                    position = pageEnd
                    continue
                }
                toSkip -= position
                accept(page, position)
                break
            }
        } catch (e: Throwable) {
            stream.close()
            throw e
        }
    }

    private fun accept(page: Page, startsAt: Long? = null) {
        packets += page.packets
        if (page.isLast) {
            val pageSamples = page.packets.size * FRAME_SAMPLES.toLong()
            val start = startsAt ?: lastGranule
            remaining = minOf(remaining, decodedInQueue(page) + (page.granule / GRANULE_PER_SAMPLE - start).coerceIn(0, pageSamples))
        }
        lastGranule = page.granule / GRANULE_PER_SAMPLE
    }

    private var lastGranule = 0L
    private fun decodedInQueue(page: Page) = (packets.size - page.packets.size) * FRAME_SAMPLES.toLong()

    /** Returns the next block of samples, or null at the end. */
    fun read(): ShortArray? {
        while (true) {
            while (packets.isEmpty()) accept(readPage(input) ?: return null)
            if (remaining <= 0) return null
            val packet = packets.removeFirst()
            var count = decoder.decode(packet, 0, packet.size, decoded, 0, decoded.size, false)
            count = minOf(count.toLong(), remaining).toInt()
            remaining -= count
            val skip = minOf(count.toLong(), toSkip).toInt()
            toSkip -= skip
            if (count > skip) return decoded.copyOfRange(skip, count)
        }
    }

    override fun close() = input.close()

    companion object {
        /** Reads the length from the last complete page, so it also works for recordings that were never closed. */
        fun durationMs(file: File): Long {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < PRE_SKIP_OFFSET + 2) return 0
                raf.seek(PRE_SKIP_OFFSET.toLong())
                val preSkip = raf.read() or (raf.read() shl 8)
                val size = minOf(raf.length(), 1L shl 17)
                val tail = ByteArray(size.toInt())
                raf.seek(raf.length() - size)
                raf.readFully(tail)
                for (i in tail.size - PAGE_HEADER downTo 0) {
                    if (tail[i] == 'O'.code.toByte() && tail[i + 1] == 'g'.code.toByte() &&
                        tail[i + 2] == 'g'.code.toByte() && tail[i + 3] == 'S'.code.toByte()
                    ) {
                        val granule = (0..7).sumOf { (tail[i + 6 + it].toLong() and 0xFF) shl (8 * it) }
                        return (granule - preSkip).coerceAtLeast(0) / 48
                    }
                }
            }
            return 0
        }
    }
}

private const val PAGE_HEADER = 27
private const val CRC_OFFSET = 22
private const val PRE_SKIP_OFFSET = PAGE_HEADER + 1 + 10 // inside OpusHead, the first packet of the file

private class Page(val granule: Long, val isLast: Boolean, val packets: List<ByteArray>)

private fun readPage(input: InputStream): Page? = try {
    val header = input.readExactly(PAGE_HEADER)
    if (header.decodeToString(0, 4) != "OggS") {
        null
    } else {
        val lacing = input.readExactly(header[26].toInt() and 0xFF)
        val packets = ArrayList<ByteArray>()
        var size = 0
        for (value in lacing) {
            size += value.toInt() and 0xFF
            if (value != 255.toByte()) {
                packets += input.readExactly(size)
                size = 0
            }
        }
        val granule = (0..7).sumOf { (header[6 + it].toLong() and 0xFF) shl (8 * it) }
        Page(granule, header[5].toInt() and FLAG_LAST != 0, packets)
    }
} catch (_: EOFException) {
    null
}

private fun InputStream.readExactly(count: Int): ByteArray {
    val bytes = ByteArray(count)
    var offset = 0
    while (offset < count) {
        val n = read(bytes, offset, count - offset)
        if (n < 0) throw EOFException()
        offset += n
    }
    return bytes
}

private fun le16(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte())
private fun le32(value: Int) = ByteArray(4) { (value shr (8 * it)).toByte() }
private fun le64(value: Long) = ByteArray(8) { (value shr (8 * it)).toByte() }

private val CRC_TABLE = IntArray(256) { index ->
    var r = index shl 24
    repeat(8) { r = if (r < 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
    r
}

private fun oggCrc(bytes: ByteArray): Int =
    bytes.fold(0) { crc, b -> (crc shl 8) xor CRC_TABLE[(crc ushr 24) xor (b.toInt() and 0xFF)] }
