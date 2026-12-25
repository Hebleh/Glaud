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

/**
 * Streams a recording back as 16 kHz samples. A file cut off mid-write simply ends early. Damaged stretches are
 * played as silence, so everything after them is still there and at the right time.
 */
class OggOpusReader(file: File, startMs: Long = 0) : Closeable {
    private val input: InputStream = file.inputStream()
    private val pages = PageReader(input)
    private val decoder = OpusDecoder(SAMPLE_RATE, 1)
    private val packets = ArrayDeque<ByteArray>()
    private val decoded = ShortArray(SAMPLE_RATE * 120 / 1000) // the longest Opus packet is 120 ms
    private var toSkip = 0L

    /** Position in samples of the next packet in the queue, and where the current page ends. */
    private var position = 0L
    private var pageEnd = 0L
    private var silence = 0L

    init {
        try {
            var first = pages.next()
            val head = first?.packets?.firstOrNull()
            require(head != null) { "Not an Opus recording: ${file.name}" }
            var preSkip = USUAL_PRE_SKIP // if the header is damaged, the audio after it still plays
            if (head.size >= 19 && head.decodeToString(0, 8) == OPUS_HEAD) {
                require(head[9].toInt() == 1) { "Only mono recordings are supported" }
                preSkip = (head[10].toInt() and 0xFF) or ((head[11].toInt() and 0xFF) shl 8)
                first = null
            }
            toSkip = preSkip / GRANULE_PER_SAMPLE + startMs * SAMPLE_RATE / 1000
            // Skip whole pages without decoding them, but keep one second of lead-in so the decoder settles.
            while (true) {
                val page = first ?: pages.next() ?: break
                first = null
                if (page.granule == 0L) continue // tags
                val end = page.granule / GRANULE_PER_SAMPLE
                if (!page.isLast && end + SAMPLE_RATE < toSkip) {
                    position = end
                    continue
                }
                toSkip -= position
                accept(page)
                break
            }
        } catch (e: Throwable) {
            input.close()
            throw e
        }
    }

    private fun accept(page: Page) {
        val end = page.granule / GRANULE_PER_SAMPLE
        val samples = page.packets.size * FRAME_SAMPLES.toLong()
        val start = if (page.isLast) maxOf(position, end - samples) else end - samples // the last page is usually trimmed
        silence = (start - position).coerceIn(0, MAX_GAP)
        packets += page.packets
        pageEnd = end
        position += silence
    }

    /** Returns the next block of samples, or null at the end. */
    fun read(): ShortArray? {
        while (true) {
            if (silence > 0) {
                val count = minOf(silence, SAMPLE_RATE / 10L).toInt()
                silence -= count
                skipped(ShortArray(count), count)?.let { return it }
                continue
            }
            if (packets.isEmpty()) {
                accept(pages.next() ?: return null)
                continue
            }
            val packet = packets.removeFirst()
            var count = try {
                decoder.decode(packet, 0, packet.size, decoded, 0, decoded.size, false)
            } catch (_: Exception) { // damaged in a way the checksum missed
                decoded.fill(0)
                FRAME_SAMPLES
            }
            count = minOf(count.toLong(), pageEnd - position).coerceAtLeast(0).toInt()
            position += count
            skipped(decoded, count)?.let { return it }
        }
    }

    private fun skipped(samples: ShortArray, count: Int): ShortArray? {
        val skip = minOf(count.toLong(), toSkip).toInt()
        toSkip -= skip
        return if (count > skip) samples.copyOfRange(skip, count) else null
    }

    override fun close() = input.close()

    companion object {
        private const val MAX_GAP = 12L * 3600 * SAMPLE_RATE

        /** Reads the length from the last complete page, so it also works for recordings that were never closed. */
        fun durationMs(file: File): Long {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < PRE_SKIP_OFFSET + 2) return 0
                raf.seek(PRE_SKIP_OFFSET - 10L)
                val head = ByteArray(12).also(raf::readFully)
                val preSkip = if (head.decodeToString(0, 8) == OPUS_HEAD) (head[10].toInt() and 0xFF) or ((head[11].toInt() and 0xFF) shl 8) else USUAL_PRE_SKIP
                // After a power cut the end of a file can be empty or damaged, so look further and further back.
                var end = raf.length()
                while (end > 0) {
                    val start = maxOf(0, end - (1 shl 17))
                    val tail = ByteArray((end - start).toInt())
                    raf.seek(start)
                    raf.readFully(tail)
                    lastPage(tail)?.let { return (it.granule - preSkip).coerceAtLeast(0) / 48 }
                    if (start == 0L) break
                    end = start + MAX_PAGE // pages can straddle two windows
                }
            }
            return 0
        }

        private fun lastPage(bytes: ByteArray): Page? {
            for (i in bytes.size - PAGE_HEADER downTo 0) if (startsPage(bytes, i)) parsePage(bytes, i, bytes.size)?.let { return it }
            return null
        }
    }
}

private const val OPUS_HEAD = "OpusHead"
private const val PAGE_HEADER = 27
private const val CRC_OFFSET = 22
private const val PRE_SKIP_OFFSET = PAGE_HEADER + 1 + 10 // inside OpusHead, the first packet of the file
private const val USUAL_PRE_SKIP = 312
private const val MAX_PAGE = PAGE_HEADER + 255 + 255 * 255

private class Page(val granule: Long, val isLast: Boolean, val packets: List<ByteArray>, val serial: Int, val sequence: Int, val size: Int) {
    var startGranule = 0L
}

/** Reads one page after another, skipping anything that is damaged. */
private class PageReader(private val input: InputStream) {
    private var buffer = ByteArray(1 shl 17)
    private var from = 0
    private var to = 0
    private var ended = false
    private var lastGranule = 0L

    /** Offset in the file just after the page that was returned last. */
    var position = 0L
        private set

    fun next(): Page? {
        while (true) {
            if (to - from < MAX_PAGE && !ended) fill()
            if (to - from < PAGE_HEADER) return null
            val page = if (startsPage(buffer, from)) parsePage(buffer, from, to) else null
            val step = page?.size ?: 1
            from += step
            position += step
            if (page != null) {
                page.startGranule = lastGranule
                lastGranule = page.granule
                return page
            }
        }
    }

    private fun fill() {
        buffer.copyInto(buffer, 0, from, to)
        to -= from
        from = 0
        while (to < buffer.size) {
            val n = input.read(buffer, to, buffer.size - to)
            if (n < 0) {
                ended = true
                return
            }
            to += n
        }
    }
}

private fun startsPage(b: ByteArray, at: Int) =
    b[at] == 'O'.code.toByte() && b[at + 1] == 'g'.code.toByte() && b[at + 2] == 'g'.code.toByte() && b[at + 3] == 'S'.code.toByte()

/** Returns null unless there is a complete page at [at] and its checksum is right. */
private fun parsePage(b: ByteArray, at: Int, end: Int): Page? {
    val count = b[at + 26].toInt() and 0xFF
    val body = at + PAGE_HEADER + count
    if (body > end) return null
    val packets = ArrayList<ByteArray>()
    var next = body
    var size = 0
    for (i in at + PAGE_HEADER until body) {
        val value = b[i].toInt() and 0xFF
        size += value
        if (next + size > end) return null
        if (value != 255) {
            packets += b.copyOfRange(next, next + size)
            next += size
            size = 0
        }
    }
    val bytes = b.copyOfRange(at, next)
    val expected = bytes.int(CRC_OFFSET)
    bytes.fill(0, CRC_OFFSET, CRC_OFFSET + 4)
    if (oggCrc(bytes) != expected) return null
    val granule = (0..7).sumOf { (bytes[6 + it].toLong() and 0xFF) shl (8 * it) }
    return Page(granule, bytes[5].toInt() and FLAG_LAST != 0, packets, bytes.int(14), bytes.int(18), bytes.size)
}

private fun buildPage(packets: List<ByteArray>, granule: Long, flags: Int, serial: Int, sequence: Int): ByteArray {
    val lacing = ArrayList<Byte>()
    for (packet in packets) {
        repeat(packet.size / 255) { lacing += 255.toByte() }
        lacing += (packet.size % 255).toByte()
    }
    val out = ByteArrayOutputStream()
    out.write("OggS".encodeToByteArray() + byteArrayOf(0, flags.toByte()) + le64(granule) + le32(serial) + le32(sequence) + le32(0))
    out.write(lacing.size)
    out.write(lacing.toByteArray())
    packets.forEach(out::write)
    return out.toByteArray().also { le32(oggCrc(it)).copyInto(it, CRC_OFFSET) }
}

private fun ByteArray.int(at: Int) = (0..3).fold(0) { all, i -> all or ((this[at + i].toInt() and 0xFF) shl (8 * i)) }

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
