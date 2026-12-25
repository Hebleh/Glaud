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

