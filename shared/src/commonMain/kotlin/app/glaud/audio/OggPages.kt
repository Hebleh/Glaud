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

internal const val FRAME_SAMPLES = SAMPLE_RATE / 50 // 20 ms
internal const val FRAMES_PER_PAGE = 50 // 1 second
internal const val GRANULE_PER_SAMPLE = 48_000 / SAMPLE_RATE // Ogg Opus always counts in 48 kHz units
internal const val BITRATE = 32_000
internal const val FLAG_FIRST = 2
internal const val FLAG_LAST = 4


internal const val OPUS_HEAD = "OpusHead"
internal const val PAGE_HEADER = 27
internal const val CRC_OFFSET = 22
internal const val PRE_SKIP_OFFSET = PAGE_HEADER + 1 + 10 // inside OpusHead, the first packet of the file
internal const val USUAL_PRE_SKIP = 312
internal const val MAX_PAGE = PAGE_HEADER + 255 + 255 * 255

internal class Page(val granule: Long, val isLast: Boolean, val packets: List<ByteArray>, val serial: Int, val sequence: Int, val size: Int) {
    var startGranule = 0L
}

/** Reads one page after another, skipping anything that is damaged. */
internal class PageReader(private val input: InputStream) {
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

internal fun startsPage(b: ByteArray, at: Int) =
    b[at] == 'O'.code.toByte() && b[at + 1] == 'g'.code.toByte() && b[at + 2] == 'g'.code.toByte() && b[at + 3] == 'S'.code.toByte()

/** Returns null unless there is a complete page at [at] and its checksum is right. */
internal fun parsePage(b: ByteArray, at: Int, end: Int): Page? {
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

internal fun buildPage(packets: List<ByteArray>, granule: Long, flags: Int, serial: Int, sequence: Int): ByteArray {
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

internal fun ByteArray.int(at: Int) = (0..3).fold(0) { all, i -> all or ((this[at + i].toInt() and 0xFF) shl (8 * i)) }

internal fun le16(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte())
internal fun le32(value: Int) = ByteArray(4) { (value shr (8 * it)).toByte() }
internal fun le64(value: Long) = ByteArray(8) { (value shr (8 * it)).toByte() }

internal val CRC_TABLE = IntArray(256) { index ->
    var r = index shl 24
    repeat(8) { r = if (r < 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
    r
}

internal fun oggCrc(bytes: ByteArray): Int =
    bytes.fold(0) { crc, b -> (crc shl 8) xor CRC_TABLE[(crc ushr 24) xor (b.toInt() and 0xFF)] }
