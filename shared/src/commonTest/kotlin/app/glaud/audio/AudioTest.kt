package app.glaud.audio

import app.glaud.data.attempt
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        val quiet = level(bursts(20.0, amplitude = 0.004f, noise = 0.0005f))
        assertTrue(rms(quiet.copyOfRange(quiet.size / 2, quiet.size)) > 0.05f)
        assertTrue(quiet.all { abs(it) <= 1f })

        val normal = bursts(20.0, amplitude = 0.3f)
        val levelled = level(normal.copyOf())
        assertTrue(abs(rms(levelled) - rms(normal)) < 0.02f)
    }

    /** At the start of a recording, and where another device goes on. Otherwise the recognizer misses the first sentence. */
    @Test
    fun theFirstWordsOfAQuietVoiceAreRaisedToo() {
        val voice = bursts(6.5, 0.004f, noise = 0.0001f).let { it.copyOfRange(SAMPLE_RATE / 2, it.size) } // begins in the middle of a word
        for (silence in listOf(0, SAMPLE_RATE * 5 / 2)) {
            val samples = bursts(2.5, 0f, noise = 0.0001f).copyOf(silence) + voice
            level(samples)
            fun loudness(seconds: Double) = (silence + seconds * SAMPLE_RATE).toInt().let { rms(samples.copyOfRange(it, it + SAMPLE_RATE / 5)) }
            assertTrue(loudness(0.0) > 0.7f * loudness(4.2), "begins at ${loudness(0.0)}, and is at ${loudness(4.2)} later")
        }
    }

    /** The finger that taps on Record bumps against the phone. That is no reason to keep the voice quiet. */
    @Test
    fun aTapAtTheStartIsNotTakenForTheVoice() {
        for (tapAt in listOf(0.0, 0.3)) {
            val samples = bursts(6.5, 0.004f, noise = 0.0001f).let { it.copyOfRange(SAMPLE_RATE / 2, it.size) } // begins in the middle of a word
            bursts(0.05, 0.3f).forEachIndexed { i, sound -> samples[(tapAt * SAMPLE_RATE).toInt() + i] += sound }
            level(samples)
            fun loudness(seconds: Double) = (seconds * SAMPLE_RATE).toInt().let { rms(samples.copyOfRange(it, it + SAMPLE_RATE / 10)) }
            assertTrue(loudness(0.1) > 0.7f * loudness(4.2), "with a tap at $tapAt s, it begins at ${loudness(0.1)}, and is at ${loudness(4.2)} later")
        }
    }

    /** A second at a time, as the transcriber does. */
    private fun level(samples: FloatArray): FloatArray {
        val leveler = SpeechLeveler()
        for (second in samples.indices step SAMPLE_RATE) leveler.process(samples, second, minOf(second + SAMPLE_RATE, samples.size))
        return samples
    }

    /** Someone bumps against the table, or another device goes on and is farther away. */
    @Test
    fun aQuietVoiceIsHeardSoonAfterSomethingLoud() {
        fun talk(seconds: Double, amplitude: Float) = bursts(seconds, amplitude, noise = 0.0001f)
        for (before in listOf(talk(2.0, 0.004f) + talk(0.3, 0.9f), talk(20.0, 0.3f))) {
            val levelled = level(before + talk(8.0, 0.004f))
            val later = before.size + 5 * SAMPLE_RATE
            val loudness = rms(levelled.copyOfRange(later, later + 2 * SAMPLE_RATE))
            assertTrue(loudness > 0.03f, "five seconds later it is at $loudness")
        }
    }

    @Test
    fun suddenLoudNoiseDoesNotClip() {
        val samples = bursts(10.0, 0.004f, 0.0005f) + bursts(1.0, 0.9f)
        assertTrue(level(samples).all { abs(it) <= 1f })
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

    /** Each second has a tone of its own, so that one can tell afterwards where it came from. */
    private fun hum(seconds: Int, first: Int) = FloatArray(seconds * SAMPLE_RATE) { 0.3f * sin(2 * PI * (first + 100 * (it / SAMPLE_RATE)) * it / SAMPLE_RATE).toFloat() }

    private fun pitch(samples: ShortArray) = (1 until samples.size).count { samples[it] >= 0 && samples[it - 1] < 0 } * SAMPLE_RATE / samples.size

    @Test
    fun partsOfOtherRecordingsStayAsTheyAre() {
        val other = File.createTempFile("glaud-other", ".opus")
        try {
            OggOpusWriter(other).use { it.write(hum(10, first = 300).toShorts()) }
            OggOpusWriter(file).use { all ->
                all.copy(other, 7_000, 10_000)
                all.copy(other, 0, 2_000)
                all.copy(other, 4_000, 60_000) // longer than it is
            }
            assertTrue(OggOpusReader.durationMs(file) in 11_000..11_060, "${OggOpusReader.durationMs(file)} ms")
            val all = readAll()
            // Away from the edges, because each part takes a moment to settle and can be a few milliseconds longer.
            fun hertz(second: Int) = pitch(all.copyOfRange(second * SAMPLE_RATE + 3_000, (second + 1) * SAMPLE_RATE - 3_000)).let { (it + 25) / 50 * 50 }
            assertEquals(listOf(1_000, 1_100, 1_200, 300, 400, 700, 800, 900, 1_000, 1_100, 1_200), (0..10).map(::hertz))
            for (start in listOf(3, 5)) assertTrue(all.copyOfRange(start * SAMPLE_RATE, start * SAMPLE_RATE + 3_000).all { abs(it.toInt()) < 20_000 }, "no bang where two parts meet")

            // A damaged page becomes silence, and everything after it keeps its time.
            val bytes = other.readBytes()
            bytes.fill(0, bytes.size / 2, bytes.size / 2 + 10)
            other.writeBytes(bytes)
            OggOpusWriter(file).use { it.copy(other, 0, 10_000) }
            assertTrue(OggOpusReader.durationMs(file) in 10_000..10_040)
            val rest = readAll()
            assertEquals(1_200, pitch(rest.copyOfRange(9 * SAMPLE_RATE + 3_000, 10 * SAMPLE_RATE - 3_000)).let { (it + 25) / 50 * 50 })
            assertEquals(1, (0..9).count { second -> rms(rest.copyOfRange(second * SAMPLE_RATE + 3_000, (second + 1) * SAMPLE_RATE - 3_000).toFloats()) < 0.05f })
        } finally {
            other.delete()
        }
    }

    /** From the phone to a computer, where nothing else may be able to read such a file. */
    @Test
    fun aRecordingFromAnotherDeviceComesInAsItIs() {
        val other = File.createTempFile("glaud-other", ".ogg")
        try {
            OggOpusWriter(other).use { it.write(hum(4, first = 300).toShorts()) }
            OggOpusWriter.append(other).use { it.write(hum(3, first = 700).toShorts()) }
            assertTrue(OggOpusWriter.import(other::inputStream, file))
            assertTrue(OggOpusReader.durationMs(file) in 7_000..7_020, "${OggOpusReader.durationMs(file)} ms")
            val (before, after) = listOf(other, file).map { of -> OggOpusReader(of).use { reader -> generateSequence { reader.read() }.fold(ShortArray(0)) { all, block -> all + block } } }
            assertTrue(before.indices.all { before[it] == after[it] }, "every sample is the same")
            for (foreign in listOf("", "RIFF", "OggS" + " ".repeat(200))) {
                other.writeText(foreign)
                assertFalse(OggOpusWriter.import(other::inputStream, file))
            }
        } finally {
            other.delete()
        }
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

    @Test
    fun stoppingWhileItIsBeingSavedKeepsTheRest() {
        OggOpusWriter(file).use { writer ->
            writer.write(ShortArray(SAMPLE_RATE))
            Thread.currentThread().interrupt() // which is how the thread that saves every few seconds ends
            attempt(writer::sync)
            assertTrue(Thread.interrupted())
            writer.write(ShortArray(SAMPLE_RATE))
        }
        assertEquals(2_000, OggOpusReader.durationMs(file))
    }
}
