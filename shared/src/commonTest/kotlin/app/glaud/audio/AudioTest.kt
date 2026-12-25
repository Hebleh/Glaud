package app.glaud.audio

import app.glaud.audio.SpeechLeveler
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.Signal
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
            return samples.toShorts().toList().chunked(1600).map { meter.measure(it.toShortArray()).second }.last()
        }
        assertEquals(Signal.Good, signalAfter(bursts(10.0, 0.1f, 0.0005f)))
        assertEquals(Signal.Quiet, signalAfter(bursts(10.0, 0.002f, 0.0002f)))
        assertEquals(Signal.Silent, signalAfter(FloatArray(5 * SAMPLE_RATE)))
    }

    @Test
    fun aDamagedStretchOnlyCostsThatStretch() {
        // Loud, quiet, loud: 20 s each.
        val samples = FloatArray(60 * SAMPLE_RATE) { (if (it / SAMPLE_RATE in 20 until 40) 0.05f else 0.5f) * sin(it * 0.1f) }
        OggOpusWriter(file).use { it.write(samples.toShorts()) }
        val bytes = file.readBytes()
        for (i in bytes.size / 4 until bytes.size / 4 + 9_000) bytes[i] = 0 // what a storage fault looks like
        file.writeBytes(bytes)
        assertEquals(60_000, OggOpusReader.durationMs(file))
        val decoded = readAll()
        assertEquals(samples.size, decoded.size, "everything after the damage must keep its time")
        fun level(second: Int) = rms(decoded.copyOfRange(second * SAMPLE_RATE, (second + 1) * SAMPLE_RATE).toFloats())
        assertTrue(level(5) > 0.3f && level(30) in 0.01f..0.1f && level(55) > 0.3f)
        assertTrue((0 until 60).count { level(it) < 0.005f } in 1..4, "too much was lost")
        assertEquals(20 * SAMPLE_RATE, readAll(startMs = 40_000).size)
    }

    @Test
    fun damageAtTheEndDoesNotHideTheRest() {
        OggOpusWriter(file).use { it.write(ShortArray(SAMPLE_RATE * 60)) }
        val intact = file.readBytes()
        file.writeBytes(intact + ByteArray(400_000)) // a power cut can leave a file longer than what was written
        assertEquals(60_000, OggOpusReader.durationMs(file))
        assertEquals(60 * SAMPLE_RATE, readAll().size)
        OggOpusWriter.append(file).use { it.write(ShortArray(SAMPLE_RATE * 5)) }
        assertTrue(OggOpusReader.durationMs(file) in 65_000..65_100)
    }

    @Test
    fun anyCutOrDamageLeavesAReadableFile() {
        val random = Random(7)
        OggOpusWriter(file).use { it.write(bursts(12.0, 0.4f, 0.1f).toShorts()) }
        val intact = file.readBytes()
        repeat(150) { round ->
            val bytes = if (round % 2 == 0) intact.copyOf(random.nextInt(200, intact.size)) else intact.copyOf()
            repeat(round % 5) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() }
            file.writeBytes(bytes)
            val length = OggOpusReader.durationMs(file)
            assertTrue(length <= 12_000)
            assertTrue(readAll().size <= 12 * SAMPLE_RATE)
            OggOpusWriter.append(file).use { it.write(ShortArray(SAMPLE_RATE)) }
            assertTrue(OggOpusReader.durationMs(file) >= length + 1_000)
        }
    }

    @Test
    fun aDamagedHeaderDoesNotLoseTheAudio() {
        OggOpusWriter(file).use { it.write(bursts(10.0, 0.4f).toShorts()) }
        val intact = file.readBytes()
        assertEquals(312, intact[38] + 256 * intact[39], "the usual value changed")
        file.writeBytes(ByteArray(100) + intact.copyOfRange(100, intact.size))
        assertEquals(10_000, OggOpusReader.durationMs(file))
        assertEquals(10 * SAMPLE_RATE, readAll().size)
    }

    @Test
    fun recordsAnySoundWithoutFailing() {
        val random = Random(3)
        val sounds = listOf<(Int) -> Short>(
            { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE },
            { random.nextInt().toShort() },
            { if (it % 4_000 < 10) Short.MIN_VALUE else 0 },
            { if (it / 3_000 % 2 == 0) Short.MAX_VALUE else 0 },
        )
        val each = SAMPLE_RATE * 5
        OggOpusWriter(file).use { writer -> for (sound in sounds) writer.write(ShortArray(each, sound)) }
        assertEquals(each * sounds.size, readAll().size)
    }
}
