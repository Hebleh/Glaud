package app.glaud.audio

import app.glaud.store.Library
import app.glaud.store.RecordingKind
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Uses stand-ins for the microphone and helper, so it never opens a real device. */
class DesktopAudioTest {
    private val root = Files.createTempDirectory("glaud").toFile()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun tone(hz: Double, rate: Int, seconds: Double, channels: Int = 1) =
        FloatArray((rate * seconds).toInt() * channels) { 0.5f * sin(2 * PI * hz * (it / channels) / rate).toFloat() }

    private fun rms(samples: FloatArray) = sqrt(samples.fold(0f) { s, x -> s + x * x } / samples.size)

    @Test
    fun resamplingKeepsSpeechAndRemovesWhatWouldFoldBack() {
        for (rate in listOf(8_000, 16_000, 44_100, 48_000)) {
            val resampler = Resampler(rate, 2)
            val out = tone(1_000.0, rate, 2.0, channels = 2).toList().chunked(882).map { resampler.process(it.toFloatArray()) }
                .fold(FloatArray(0)) { a, b -> a + b }
            assertTrue(abs(out.size - 32_000) < 40, "$rate Hz gave ${out.size} samples")
            assertEquals(0.3535f, rms(out.copyOfRange(2_000, 30_000)), 0.01f, "$rate Hz")
        }
        val tooHigh = Resampler(48_000, 1).process(tone(12_000.0, 48_000, 1.0))
        assertTrue(rms(tooHigh.copyOfRange(1_000, 15_000)) < 0.005f)
    }

    /** Plays the part of the helper: a header, half a second of tone, then "device changed". */
    private class FakeHelper(private val code: Int, amplitude: Float) : Process() {
        private val audio = ByteBuffer.allocate(24_000 * 2 * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(24_000) { i -> repeat(2) { putFloat(amplitude * sin(i * 0.05).toFloat()) } }
        }.array()
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream("GLAUD 48000 2\n".encodeToByteArray() + audio)
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun waitFor() = code
        override fun exitValue() = code
        override fun destroy() = Unit
    }

    @Test
    fun mixesComputerAudioAndRestartsWhenHeadphonesAreSwapped() {
        var starts = 0
        val computer = ComputerAudio { if (starts++ < 2) FakeHelper(code = 3, amplitude = 0.5f) else null }
        val heard = FloatArray(16_000 * 2)
        val source = MixedSource(SilentSource(), computer)
        var filled = 0
        while (filled < heard.size) {
            val buffer = ShortArray(1_600)
            val n = source.read(buffer)
            buffer.toFloats(n).copyInto(heard, filled)
            filled += n
        }
        source.close()
        assertEquals(3, starts)
        val loud = heard.count { abs(it) > 0.05f } / 16_000.0
        assertTrue(loud in 0.8..1.05, "heard $loud s of the two half-second clips")
    }

    @Test
    fun recordsMarksAndSavesToTheLibrary() = runBlocking {
        val library = Library(root)
        val saved = ArrayList<String>()
        val recorder = Recorder(library, CoroutineScope(Dispatchers.Default)) { saved += it.id }
        recorder.start(RecordingKind.Class) { SilentSource() }
        recorder.start(RecordingKind.Meeting) { error("a second recording must not start") }
        withTimeout(5_000) { recorder.live.first { (it?.elapsedMs ?: 0) >= 1_200 } }
        recorder.mark("exam")
        recorder.stop()
        withTimeout(5_000) { recorder.isRecording.first { !it } }
        val recording = library.items.value.single().recording
        assertEquals(listOf(recording.id), saved)
        assertTrue(recording.marks.single().atMs >= 1_200)
        assertTrue(assertNotNull(recording.durationMs) >= 1_200)
    }

    @Test
    fun aCallGoesOnWithoutAMicrophone() {
        val unplugged = object : PcmSource {
            override fun read(buffer: ShortArray) = 0.also { Thread.sleep(20) }
            override fun close() = Unit
        }
        val source = MixedSource(unplugged, ComputerAudio { null })
        val until = System.nanoTime() + 2_500_000_000
        var samples = 0
        while (System.nanoTime() < until) samples += source.read(ShortArray(1_600))
        source.close()
        assertTrue(samples in SAMPLE_RATE..2 * SAMPLE_RATE, "got $samples")
    }

    @Test
    fun exportsWavFilesThatChatAppsCanOpen() {
        val recording = File(root, "lecture.opus")
        OggOpusWriter(recording).use { it.write(ShortArray(SAMPLE_RATE * 3) { i -> (8_000 * sin(i * 0.1)).toInt().toShort() }) }
        val wav = exportWav(recording, root, "Lecture").single()
        javax.sound.sampled.AudioSystem.getAudioInputStream(wav).use { stream ->
            assertEquals(3L * SAMPLE_RATE, stream.frameLength)
            assertEquals(SAMPLE_RATE.toFloat(), stream.format.sampleRate)
        }
        val back = File(root, "back.opus")
        importAudioFile(wav, back)
        assertEquals(3_000, OggOpusReader.durationMs(back))
    }

    @Test
    fun importsWavFiles() {
        val source = File("../models/test/3-two-speakers-en.wav") // 44.1 kHz
        org.junit.Assume.assumeTrue(source.exists())
        val target = File(root, "out.opus")
        importAudioFile(source, target)
        assertEquals(54_809.0, OggOpusReader.durationMs(target).toDouble(), 60.0)
    }

    @Test
    fun importsOtherFormatsThroughFfmpeg() {
        val hasFfmpeg = runCatching { ProcessBuilder("ffmpeg", "-version").redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue("ffmpeg is not installed", hasFfmpeg)
        val m4a = File(root, "call.m4a")
        ProcessBuilder("ffmpeg", "-v", "error", "-nostdin", "-f", "lavfi", "-i", "sine=frequency=440:duration=3", m4a.path).inheritIO().start().waitFor()
        val target = File(root, "out.opus")
        importAudioFile(m4a, target)
        assertEquals(3_000.0, OggOpusReader.durationMs(target).toDouble(), 80.0)
        val notAudio = File(root, "notes.txt").apply { writeText("hello") }
        kotlin.test.assertFailsWith<IllegalStateException> { importAudioFile(notAudio, File(root, "bad.opus")) }
    }
}
