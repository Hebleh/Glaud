package app.glaud.speech

import app.glaud.data.KnownVoice
import app.glaud.data.Transcript
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.eval.compareWords
import app.glaud.eval.plainWords
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

/** Runs the real models. Skipped unless they have been downloaded to `models/` (see docs/DEVELOPING.md). */
class RealSpeechTest {
    private val models = File("../models")

    private fun transcribe(wav: String, labelSpeakers: Boolean, known: List<KnownVoice> = emptyList(), repeats: Int = 1): Transcript {
        val source = File(models, "test/$wav")
        assumeTrue("models not downloaded", source.exists() && File(models, "parakeet/encoder.int8.onnx").exists())
        val opus = File.createTempFile("glaud", ".opus")
        try {
            val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
            val bytes = AudioSystem.getAudioInputStream(format, AudioSystem.getAudioInputStream(source)).use { it.readAllBytes() }
            val samples = ShortArray(bytes.size / 2) { ((bytes[2 * it + 1].toInt() shl 8) or (bytes[2 * it].toInt() and 0xFF)).toShort() }
            OggOpusWriter(opus).use { writer -> repeat(repeats) { writer.write(samples) } }
            val started = System.nanoTime()
            val transcript = Transcriber(sherpaModels(models, threads = 4), known).transcribe(opus, labelSpeakers)
            val took = (System.nanoTime() - started) / 1e9
            val length = repeats * samples.size / SAMPLE_RATE.toDouble()
            println("== $wav: %.1f s of audio in %.1f s (%.0fx)\n${transcript.toText()}".format(length, took, length / took))
            return transcript
        } finally {
            opus.delete()
        }
    }

    private fun lectureErrorRate(wav: String): Double {
        val heard = transcribe(wav, labelSpeakers = false).segments.joinToString(" ") { it.text }
        val rate = compareWords(plainWords(File(models, "test/lecture.txt").readText()), plainWords(heard)).rate
        println("== $wav word error rate: %.1f%%".format(rate * 100))
        return rate
    }

    @Test
    fun understandsALectureUpClose() = assertTrue(lectureErrorRate("lecture-near.wav") < 0.05)

    @Test
    fun understandsALectureFromTheBackOfTheRoom() = assertTrue(lectureErrorRate("lecture-far.wav") < 0.10)

    /** Takes minutes, so it only runs with the environment variable GLAUD_LONG=1. */
    @Test
    fun staysAccurateThroughALongClass() {
        assumeTrue("GLAUD_LONG is not set", System.getenv("GLAUD_LONG") == "1")
        val repeats = 12 // almost 13 minutes, which is more than one block of speaker labeling
        val transcript = transcribe("lecture-far.wav", labelSpeakers = true, repeats = repeats)
        val expected = plainWords(File(models, "test/lecture.txt").readText()).let { words -> List(repeats) { words }.flatten() }
        val rate = compareWords(expected, plainWords(transcript.segments.joinToString(" ") { it.text })).rate
        println("== long class: %.1f%% word errors, ${transcript.speakers.size} speaker(s)".format(rate * 100))
        assertTrue(rate < 0.10)
        assertEquals(1, transcript.speakers.size)
        assertEquals(transcript.segments.sortedBy { it.startMs }, transcript.segments)
    }

    @Test
    fun tellsTwoSpeakersApartAndRemembersThem() {
        val first = transcribe("3-two-speakers-en.wav", labelSpeakers = true)
        assertEquals(2, first.speakers.size)
        val known = first.speakers.mapIndexed { i, s -> KnownVoice(listOf("Ana", "Ben")[i], s.voiceprint) }
        val again = transcribe("3-two-speakers-en.wav", labelSpeakers = true, known)
        assertEquals(listOf("Ana", "Ben"), again.speakers.map { it.name })
    }
}
