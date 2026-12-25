package app.glaud.speech

import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StretchSpeakersTest {
    @Test
    fun cutsAtPausesAndAssignsWordsToTheirStretch() {
        val words = listOf(Word("a", 0, 1_000), Word("b", 1_200, 2_000), Word("c", 2_500, 3_000))
        val stretches = cutSpeech(words).map { it.copy(speaker = 2) }
        assertEquals(listOf(0L to 2_000L, 2_500L to 3_000L), stretches.map { it.startMs to it.endMs })
        assertEquals(listOf(2, 2, 2), assignStretchSpeakers(words, stretches).map { it.second })
    }

    @Test
    fun longSpeechIsCutIntoShortStretches() {
        val words = (0 until 12).map { Word("w$it", it * 400L, it * 400L + 300) }
        val stretches = cutSpeech(words)
        assertTrue(stretches.all { it.endMs - it.startMs <= 4_000 })
        assertEquals(words.first().startMs, stretches.first().startMs)
        assertEquals(words.last().endMs, stretches.last().endMs)
    }

    @Test
    fun nonFiniteVoiceprintsAreIgnored() {
        val folder = Files.createTempDirectory("glaud-stretches").toFile()
        try {
            val audio = File(folder, "audio.opus")
            OggOpusWriter(audio).use { it.write(ShortArray(SAMPLE_RATE * 3) { 100 }) }
            val models = object : SpeechModels {
                override fun recognizer(): Recognizer = error("not used")
                override fun speechDetector(): SpeechDetector = error("not used")
                override fun voiceprintReader() = object : VoiceprintReader {
                    override fun read(samples: FloatArray) = floatArrayOf(Float.NaN, 1f)
                    override fun close() = Unit
                }
            }
            val (stretches, speakers) = findStretchSpeakers(
                audio, listOf(Word("a", 0, 1_000), Word("b", 2_000, 3_000)), models, emptyList(),
            ) { }
            assertEquals(2, stretches.size)
            assertTrue(stretches.all { it.speaker == null })
            assertTrue(speakers.isEmpty())
        } finally {
            folder.deleteRecursively()
        }
    }
}
