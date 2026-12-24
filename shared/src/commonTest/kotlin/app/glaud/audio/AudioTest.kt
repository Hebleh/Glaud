package app.glaud.audio

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioTest {
    private val file = File.createTempFile("glaud", ".opus")

    @AfterTest
    fun cleanUp() {
        file.delete()
    }

    /** Bursts of tone separated by pauses, which is close enough to speech for level tracking. */
    private fun bursts(seconds: Double, amplitude: Float, noise: Float = 0f): FloatArray {
        val random = Random(1)
        return FloatArray((seconds * SAMPLE_RATE).toInt()) { i ->
            val talking = (i / (SAMPLE_RATE / 2)) % 3 != 2
            val tone = if (talking) amplitude * sin(2 * PI * 300 * i / SAMPLE_RATE).toFloat() else 0f
            tone + noise * (random.nextFloat() * 2 - 1)
        }
    }

    private fun readAll(startMs: Long = 0): ShortArray = OggOpusReader(file, startMs).use { reader ->
        generateSequence { reader.read() }.fold(ShortArray(0)) { all, block -> all + block }
    }

    private fun rms(samples: FloatArray) = sqrt(samples.fold(0f) { s, x -> s + x * x } / samples.size)

    @Test
    fun keepsExactLengthAndSound() {
        val original = bursts(3.217, 0.3f)
        OggOpusWriter(file).use { it.write(original.toShorts()) }
        val decoded = readAll()
        assertEquals(original.size, decoded.size)
        assertEquals(3217, OggOpusReader.durationMs(file), "duration should match what was written")
        assertTrue(abs(rms(decoded.toFloats()) - rms(original)) < 0.02f)
    }

    @Test
    fun emptyRecordingIsReadable() {
        OggOpusWriter(file).close()
        assertEquals(0, readAll().size)
    }

    @Test
    fun survivesBeingKilledMidWrite() {
        val writer = OggOpusWriter(file)
        writer.write(bursts(10.5, 0.3f).toShorts())
        // No close(): copy what is on disk right now, then cut it in the middle of a page.
        val bytes = file.readBytes()
        writer.close()
        file.writeBytes(bytes.copyOf(bytes.size - 100))
        val seconds = readAll().size / SAMPLE_RATE.toDouble()
        assertTrue(seconds in 8.9..10.0, "kept $seconds s")
        assertTrue(OggOpusReader.durationMs(file) in 8_900..10_100)
    }

    @Test
    fun startsPlaybackPartWay() {
        // Silence, then a tone from 5 s on.
        val samples = FloatArray(8 * SAMPLE_RATE) { if (it < 5 * SAMPLE_RATE) 0f else 0.3f * sin(it * 0.1f) }
        OggOpusWriter(file).use { it.write(samples.toShorts()) }
        val rest = readAll(startMs = 5_500)
        assertEquals((2.5 * SAMPLE_RATE).toInt(), rest.size)
        assertTrue(rms(rest.toFloats()) > 0.15f)
        assertEquals(0, readAll(startMs = 60_000).size)
    }

    @Test
    fun raisesQuietSpeechWithoutTouchingNormalSpeech() {
        val quiet = SpeechLeveler().process(bursts(20.0, amplitude = 0.004f, noise = 0.0005f))
        assertTrue(rms(quiet.copyOfRange(quiet.size / 2, quiet.size)) > 0.05f)
        assertTrue(quiet.all { abs(it) <= 1f })

        val normal = bursts(20.0, amplitude = 0.3f)
        val levelled = SpeechLeveler().process(normal.copyOf())
        assertTrue(abs(rms(levelled) - rms(normal)) < 0.02f)
    }

    @Test
    fun suddenLoudNoiseDoesNotClip() {
        val samples = bursts(10.0, 0.004f, 0.0005f) + bursts(1.0, 0.9f)
        assertTrue(SpeechLeveler().process(samples).all { abs(it) <= 1f })
    }

    @Test
    fun meterWarnsAboutQuietAndDeadMicrophones() {
        fun signalAfter(samples: FloatArray): Signal {
            val meter = SignalMeter()
            return samples.toShorts().toList().chunked(1600).map { meter.measure(it.toShortArray(), it.size).second }.last()
        }
        assertEquals(Signal.Good, signalAfter(bursts(10.0, 0.1f, 0.0005f)))
        assertEquals(Signal.Quiet, signalAfter(bursts(10.0, 0.002f, 0.0002f)))
        assertEquals(Signal.Silent, signalAfter(FloatArray(5 * SAMPLE_RATE)))
    }

    private class FakeSource(private val blocks: Int, private val failAt: Int = -1) : PcmSource {
        var served = 0
        var closed = false
        override fun read(buffer: ShortArray): Int {
            if (served == failAt) error("microphone unplugged")
            if (served >= blocks) return -1
            served++
            return buffer.size
        }
        override fun close() { closed = true }
    }

    private fun record(source: FakeSource): Pair<Long, Throwable?> {
        val done = CountDownLatch(1)
        var result: Pair<Long, Throwable?>? = null
        RecordingEngine("test", file, source) { ms, error -> result = ms to error; done.countDown() }.start()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertTrue(source.closed)
        return assertNotNull(result)
    }

    @Test
    fun recordsUntilTheSourceEnds() {
        val (ms, error) = record(FakeSource(blocks = 25))
        assertNull(error)
        assertEquals(2_500, ms)
        assertEquals(2_500, OggOpusReader.durationMs(file))
    }

    @Test
    fun keepsAudioWhenTheMicrophoneFails() {
        val (ms, error) = record(FakeSource(blocks = 25, failAt = 12))
        assertEquals("microphone unplugged", error?.message)
        assertEquals(1_200, ms)
        assertEquals(1_200, OggOpusReader.durationMs(file))
    }
}
