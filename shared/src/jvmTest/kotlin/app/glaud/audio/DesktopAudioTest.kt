package app.glaud.audio

import app.glaud.recording.Recorder
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.PcmSource
import app.glaud.store.Library
import app.glaud.data.RecordingKind
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Uses stand-ins for the microphone and helper, so it never opens a real device. */
class DesktopAudioTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val scope = CoroutineScope(Dispatchers.Default)

    @AfterTest
    fun cleanUp() {
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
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

    /** The weights are worked out once and then used again, also for the next block. That must not change the sound. */
    @Test
    fun resamplingInBlocksMatchesTheFormula() {
        for (rate in listOf(8_000, 11_025, 44_100, 48_000, 96_000)) {
            val random = Random(rate)
            val input = FloatArray(rate / 5) { random.nextFloat() * 2 - 1 }
            val resampler = Resampler(rate, 1)
            var used = 0
            val out = generateSequence { minOf(1 + random.nextInt(900), input.size - used).takeIf { it > 0 } }
                .flatMap { size -> resampler.process(input.copyOfRange(used, used + size)).toList().also { used += size } }.toList()
            val cutoff = minOf(1.0, 16_000.0 / rate) * 0.94
            val reach = (12 / cutoff).toInt() + 1
            assertTrue(out.size > 3_000, "$rate Hz gave ${out.size} samples")
            for ((k, sample) in out.withIndex()) {
                val at = k * rate / 16_000.0
                val expected = input.indices.filter { abs(it - at) < reach }.sumOf {
                    val angle = PI * (it - at) * cutoff
                    input[it] * (if (abs(angle) < 1e-9) 1.0 else sin(angle) / angle) * cutoff * (0.5 + 0.5 * cos(PI * (it - at) / reach))
                }
                assertEquals(expected, sample.toDouble(), 1e-5, "$rate Hz, sample $k")
            }
        }
    }

    /** Plays the part of the helper: a header, then a tone of [loudness] for so many seconds each. Ends with [code] at once, or when told to. */
    private class FakeHelper(private val code: Int, vararg loudness: Pair<Float, Double>, private val staysOpen: Boolean = false) : Process() {
        private val audio = loudness.map { (amplitude, seconds) ->
            ByteBuffer.allocate((48_000 * seconds).toInt() * 2 * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
                repeat(capacity() / 8) { i -> repeat(2) { putFloat(amplitude * sin(i * 0.05).toFloat()) } }
            }.array()
        }
        val allRead = CountDownLatch(1)
        private val ended = CountDownLatch(1)
        private val end = object : InputStream() {
            override fun read(): Int {
                allRead.countDown()
                if (staysOpen) ended.await()
                return -1
            }
        }

        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream(): InputStream =
            SequenceInputStream(ByteArrayInputStream(audio.fold("GLAUD 48000 2\n".encodeToByteArray()) { a, b -> a + b }), end)
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun waitFor() = code
        override fun exitValue() = code
        override fun destroy() = ended.countDown()
    }

    private fun ShortArray.secondsOfTone() = count { abs(it.toInt()) > 1_600 } / 16_000.0 / 0.938 // the rest is on its way through zero

    /** What is recorded within [seconds] after the computer has played [loudness] all at once. */
    private fun recordAfter(seconds: Int, vararg loudness: Pair<Float, Double>): ShortArray {
        val helper = FakeHelper(code = 0, *loudness, staysOpen = true)
        val recorded = ShortArray(SAMPLE_RATE * seconds)
        ComputerAudio { helper }.use { computer ->
            assertTrue(helper.allRead.await(20, TimeUnit.SECONDS))
            for (at in recorded.indices step 1_600) ShortArray(1_600).also { computer.mixInto(it, it.size) }.copyInto(recorded, at)
        }
        return recorded
    }

    @Test
    fun keepsAllOfACallWhenTheMicrophoneArrivesLate() {
        assertEquals(12.0, recordAfter(12, 0.5f to 12.0).secondsOfTone(), 0.1)
    }

    @Test
    fun makesUpForADelayDuringAPause() {
        val recorded = recordAfter(12, 0.5f to 6.0, 0f to 4.0, 0.5f to 2.0)
        assertEquals(8.0, recorded.secondsOfTone(), 0.1)
        assertEquals(2.0, recorded.copyOfRange(SAMPLE_RATE * 6, SAMPLE_RATE * 9).secondsOfTone(), 0.1, "the pause was not used to catch up")
    }

    @Test
    fun knowsWhetherTheComputerIsHeard() {
        fun heard(helper: FakeHelper): Boolean? = MixedSource(SilentSource(), ComputerAudio { helper }).use { source ->
            assertTrue(helper.allRead.await(20, TimeUnit.SECONDS))
            source.computerHeard
        }
        assertEquals(true, heard(FakeHelper(code = 0, 0.1f to 1.0, staysOpen = true)))
        assertEquals(false, heard(FakeHelper(code = 0, 0f to 1.0, staysOpen = true))) // a Mac without the permission
        assertNull(SilentSource().computerHeard)

        val starts = AtomicInteger()
        ComputerAudio { if (starts.getAndIncrement() == 0) FakeHelper(code = 3, 0.1f to 1.0) else null }.use { computer ->
            val until = System.nanoTime() + 10_000_000_000
            while (starts.get() < 2 && System.nanoTime() < until) Thread.sleep(20)
            Thread.sleep(50)
            assertEquals(false, computer.heard, "it was heard before, but not since")
        }
    }

    /** A microphone with [seconds] of sound, after which it is as good as unplugged. */
    private fun fakeMicrophone(seconds: Double, value: Byte = 1, onClose: () -> Unit = {}): TargetDataLine {
        var left = (SAMPLE_RATE * 2 * seconds).toInt()
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TargetDataLine::class.java)) { _, method, arguments ->
            when (method.name) {
                "available" -> left
                "read" -> (arguments[2] as Int).also {
                    check(it <= left) { "would wait forever" }
                    (arguments[0] as ByteArray).fill(value, 0, it)
                    left -= it
                }
                "close" -> onClose()
                else -> null
            }
        } as TargetDataLine
    }

    @Test
    fun switchesToAnotherMicrophoneWhenOneIsUnplugged() {
        var closed = 0
        val lines = ArrayDeque(listOf(fakeMicrophone(1.0) { closed++ }, null, fakeMicrophone(2.0)))
        val source = MicrophoneSource { lines.removeFirst() ?: throw LineUnavailableException() }
        assertTrue(source.isConnected)
        val until = System.nanoTime() + 8_000_000_000
        var samples = 0
        while (samples < SAMPLE_RATE * 3 && System.nanoTime() < until) samples += source.read(ShortArray(1_600))
        assertEquals(SAMPLE_RATE * 3, samples)
        assertEquals(1, closed)
        source.close()
        assertEquals(-1, source.read(ShortArray(1_600)))
    }

    @Test
    fun opensTheMicrophoneAgainWhenItOnlySendsZeros() {
        var closed = 0
        val lines = ArrayDeque(listOf(fakeMicrophone(5.0, value = 0) { closed++ }, fakeMicrophone(1.0)))
        val source = MicrophoneSource(deadAfterMs = 2_000) { lines.removeFirst() }
        var silent = 0
        var heard = 0
        while (heard < SAMPLE_RATE && silent < SAMPLE_RATE * 5) {
            val buffer = ShortArray(1_600)
            val n = source.read(buffer)
            if (buffer.any { it != 0.toShort() }) heard += n else silent += n
        }
        source.close()
        assertEquals(SAMPLE_RATE * 2, silent)
        assertEquals(SAMPLE_RATE, heard)
        assertEquals(1, closed)
    }

    @Test
    fun readsWhatMacOsSaysAboutMicrophones() {
        val report = """{ "SPAudioDataType" : [ { "_items" : [
            { "_name" : "BlackHole 2ch", "coreaudio_device_input" : 2, "coreaudio_device_output" : 2, "coreaudio_device_transport" : "coreaudio_device_type_virtual" },
            { "_name" : "MacBook Air Microphone", "coreaudio_default_audio_input_device" : "spaudio_yes", "coreaudio_device_input" : 1,
              "coreaudio_device_transport" : "coreaudio_device_type_builtin", "coreaudio_input_source" : "MacBook Air Microphone" },
            { "_name" : "MacBook Air Speakers", "coreaudio_device_output" : 2, "coreaudio_device_transport" : "coreaudio_device_type_builtin" }
        ], "_name" : "coreaudio_device" } ] }"""
        val expected = listOf(MacMicrophone("BlackHole 2ch", "virtual", false), MacMicrophone("MacBook Air Microphone", "builtin", true))
        assertEquals(expected, parseMicrophones(report))
    }

    /** Starts a class while the first of [connections] is the microphone chosen in macOS. */
    private fun startClass(vararg connections: String, opens: List<String?>, shows: String?, broken: String? = null) {
        val opened = ArrayList<String?>()
        val microphones = connections.mapIndexed { i, connection -> MacMicrophone(connection, connection, isChosen = i == 0) }
        val source = MicrophoneSource(forClass = true, listMicrophones = { microphones }) { name ->
            opened += name
            if (name != null && name == broken) throw LineUnavailableException()
            fakeMicrophone(1.0)
        }
        assertEquals(opens, opened, "opened with ${connections.toList()}")
        assertEquals(shows, source.microphoneName, "shown with ${connections.toList()}")
        source.close()
    }

    @Test
    fun aClassIsNotRecordedWithAirPods() {
        startClass("bluetooth", "builtin", opens = listOf("builtin"), shows = "builtin")
        startClass("virtual", "bluetooth", "builtin", opens = listOf("builtin"), shows = "builtin")
        startClass("unknown", "builtin", opens = listOf("builtin"), shows = "builtin")
        startClass("builtin", "bluetooth", opens = listOf(null), shows = "builtin")
        startClass("usb", "builtin", opens = listOf(null), shows = "usb") // it is plugged in on purpose
        startClass("bluetooth", opens = listOf(null), shows = "bluetooth") // there is no other
        startClass(opens = listOf(null), shows = null) // macOS did not answer
        startClass("bluetooth", "builtin", broken = "builtin", opens = listOf("builtin", null), shows = "bluetooth")
    }

    @Test
    fun aCallUsesTheMicrophoneChosenInTheSystem() {
        val opened = ArrayList<String?>()
        val source = MicrophoneSource(listMicrophones = { listOf(MacMicrophone("AirPods", "bluetooth", true), MacMicrophone("Mac", "builtin", false)) }) {
            opened += it
            fakeMicrophone(1.0)
        }
        val until = System.nanoTime() + 5_000_000_000
        while (source.microphoneName == null && System.nanoTime() < until) Thread.sleep(10)
        assertEquals("AirPods", source.microphoneName)
        assertEquals(listOf<String?>(null), opened)
        source.close()
    }

    @Test
    fun mixesComputerAudioAndRestartsWhenHeadphonesAreSwapped() {
        var starts = 0
        val computer = ComputerAudio { if (starts++ < 2) FakeHelper(code = 3, 0.5f to 0.5) else null }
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
        val recorder = Recorder(library, scope) { saved += it.id }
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
    fun aMacImportsBothSidesOfStereoFilesWithoutFfmpeg() {
        org.junit.Assume.assumeTrue("not a Mac", CaptureHelper.isMac)
        val rightSideOnly = ByteBuffer.allocate(SAMPLE_RATE * 3 * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until SAMPLE_RATE * 3) rightSideOnly.putShort(0).putShort((sin(2 * PI * 440 * i / SAMPLE_RATE) * 16_000).toInt().toShort())
        val wav = File(root, "call.wav")
        val stereo = AudioFormat(SAMPLE_RATE.toFloat(), 16, 2, true, false)
        AudioSystem.write(AudioInputStream(ByteArrayInputStream(rightSideOnly.array()), stereo, SAMPLE_RATE * 3L), AudioFileFormat.Type.WAVE, wav)
        for ((container, codec) in listOf("m4af" to "aac", "flac" to "flac")) {
            val source = File(root, "call.$container")
            assertEquals(0, ProcessBuilder("afconvert", "-f", container, "-d", codec, wav.path, source.path).inheritIO().start().waitFor())
            val target = File(root, "$container.opus")
            assertTrue(importWithMac(source, target), container)
            assertEquals(3_000.0, OggOpusReader.durationMs(target).toDouble(), 150.0, container)
            val loudest = OggOpusReader(target).use { reader -> generateSequence { reader.read() }.maxOf { block -> block.maxOf { abs(it.toInt()) } } }
            assertTrue(loudest > 4_000, "$container: $loudest")
        }
        assertTrue(!importWithMac(File(root, "notes.txt").apply { writeText("hello") }, File(root, "bad.opus")))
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
