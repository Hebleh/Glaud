package app.glaud.speech

import app.glaud.Transcript
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranscriberTest {
    private fun words(vararg items: Triple<String, Long, Long>) = items.map { Word(it.first, it.second, it.third) }

    @Test
    fun joinsWordPieces() {
        val tokens = listOf(Token(" Photo", 0f), Token("syn", 0.2f), Token("thesis", 0.4f), Token(" works", 1f), Token(".", 1.3f))
        val words = joinTokens(tokens, offsetMs = 10_000, chunkEndMs = 12_000)
        assertEquals(listOf("Photosynthesis", "works."), words.map { it.text })
        assertEquals(listOf(10_000L to 11_000L, 11_000L to 12_000L), words.map { it.startMs to it.endMs })
    }

    /** Treats any window louder than 0.01 as speech. */
    private object LoudnessDetector : SpeechDetector {
        override fun speechProbability(window: FloatArray) = if (window.any { it > 0.01f }) 1f else 0f
        override fun close() = Unit
    }

    private fun chunk(seconds: Int, level: (Double) -> Float): List<SpeechChunk> {
        val chunker = SpeechChunker(LoudnessDetector)
        val audio = FloatArray(seconds * SAMPLE_RATE) { level(it / SAMPLE_RATE.toDouble()) }
        return audio.toList().chunked(7_000).flatMap { chunker.add(it.toFloatArray()) } + chunker.finish()
    }

    @Test
    fun nonStopTalkingIsCutAtQuietMomentsAndNothingIsLost() {
        // Dips for 0.2 s every 5 seconds, but never a real pause.
        val chunks = chunk(300) { t -> if (t % 5 < 0.2) 0.02f else 0.3f }
        assertTrue(chunks.all { it.samples.size <= SpeechChunker.MAX_CHUNK })
        assertEquals(300 * SAMPLE_RATE, chunks.sumOf { it.samples.size })
        chunks.drop(1).forEach { assertTrue(it.startSample / SAMPLE_RATE.toDouble() % 5 < 0.2, "cut at ${it.startSample}") }
        for ((a, b) in chunks.zipWithNext()) assertEquals(a.startSample + a.samples.size, b.startSample)
    }

    @Test
    fun silenceIsDroppedButTheStartOfSpeechIsKept() {
        val chunks = chunk(200) { t -> if (t in 60.0..70.0 || t in 150.0..155.0) 0.3f else 0f }
        assertEquals(2, chunks.size)
        assertTrue(chunks[0].startSample in 59L * SAMPLE_RATE..60L * SAMPLE_RATE)
        assertTrue(chunks[0].samples.size in 10 * SAMPLE_RATE..13 * SAMPLE_RATE)
        assertTrue(chunk(60) { 0f }.isEmpty())
    }

    @Test
    fun sentencesStayWithTheSpeakerWhoBeganThem() {
        val w = listOf("they", "have", "learned", "from.", "Okay.", "And", "then").mapIndexed { i, t -> Word(t, i * 100L, i * 100L + 90) }
        assertEquals(listOf(0, 0, 0, 0, 1, 1, 1), finishSentences(w.zip(listOf(0, 0, 0, 1, 1, 1, 1))).map { it.second })
    }

    @Test
    fun breaksOnSpeakerChangeAndPause() {
        val w = words(Triple("Any", 0, 200), Triple("questions?", 200, 700), Triple("Yes.", 900, 1200), Triple("Later.", 9_000, 9_500))
        val segments = buildSegments(listOf(w[0] to 0, w[1] to 0, w[2] to 1, w[3] to 1))
        assertEquals(listOf("Any questions?", "Yes.", "Later."), segments.map { it.text })
        assertEquals(listOf(0, 1, 1), segments.map { it.speaker })
    }

    @Test
    fun removesSpeakerFlicker() {
        val w = (0 until 7).map { Word("w$it", it * 100L, it * 100L + 90) }
        val smoothed = smooth(w.zip(listOf(0, 0, 0, 1, 0, 0, 0)))
        assertEquals(List(7) { 0 }, smoothed.map { it.second })
    }

    @Test
    fun wordsFarFromAnyTurnHaveNoSpeaker() {
        val assigned = assignSpeakers(
            words(Triple("a", 0, 100), Triple("b", 1_500, 1_600), Triple("c", 20_000, 20_100)),
            listOf(Turn(0, 500, 3), Turn(1_400, 2_000, 4)),
        )
        assertEquals(listOf(3, 4, null), assigned.map { it.second })
    }

    @Test
    fun linksVoicesAcrossBlocksAndNamesKnownPeople() {
        val linker = SpeakerLinker(listOf(KnownVoice("Dr. Lee", listOf(0.9f, 0.1f, 0f))))
        linker.add(floatArrayOf(0f, 1f, 0f), 8_000) // a student's question
        linker.add(floatArrayOf(1f, 0f, 0f), 60_000)
        linker.add(floatArrayOf(0f, 0f, 1f), 400) // a cough
        linker.add(floatArrayOf(0.95f, 0.2f, 0f), 50_000) // the professor again, in the next block
        val linked = linker.link()
        val (student, professor, cough, professorAgain) = linked.speakerOf
        assertEquals(professor, professorAgain)
        assertNull(cough)
        assertEquals(setOf(professor to "Dr. Lee", student to null), linked.speakers.map { it.id to it.name }.toSet())
    }

    @Test
    fun scrapsOfSpeechDoNotBecomeNewPeople() {
        val ana = floatArrayOf(1f, 0f, 0f, 0f)
        val ben = floatArrayOf(0f, 1f, 0f, 0f)
        val noisyAna = floatArrayOf(0.35f, 0.1f, 0.9f, 0f) // what a few seconds of Ana sound like with others talking
        val linker = SpeakerLinker(listOf(KnownVoice("Cleo", listOf(0.4f, 0f, 0f, 0.9f))))
        linker.add(ana, 200_000)
        linker.add(ben, 100_000)
        linker.add(noisyAna, 6_000)
        linker.add(floatArrayOf(0.4f, 0f, 0f, 0.9f), 4_000) // resembles Ana too, but is someone already named
        val linked = linker.link()
        assertEquals(3, linked.speakers.size)
        assertEquals(linked.speakerOf[0], linked.speakerOf[2])
        assertEquals("Cleo", linked.speakers.single { it.id == linked.speakerOf[3] }.name)
    }

    /** Stands in for the models: one word per second of audio, and the voice changes in the second block. */
    private class FakeModels : SpeechModels {
        val open = mutableSetOf<String>()
        var mostOpen = 0
        fun opened(name: String): () -> Unit {
            open += name
            mostOpen = maxOf(mostOpen, open.size)
            return { open -= name }
        }

        override fun recognizer() = object : Recognizer {
            val done = opened("recognizer")
            override fun recognize(samples: FloatArray) = listOf(Token(" word", 0f), Token(" word.", 1f))
            override fun close() = done()
        }
        override fun speechDetector() = object : SpeechDetector {
            val done = opened("detector")
            override fun speechProbability(window: FloatArray) = 1f
            override fun close() = done()
        }
        override fun turnDetector() = object : TurnDetector {
            val done = opened("turns")
            override fun turns(samples: FloatArray) = listOf(Turn(0, samples.size * 1000L / SAMPLE_RATE, 0))
            override fun close() = done()
        }
        override fun voiceprintReader() = object : VoiceprintReader {
            val done = opened("voiceprint")
            var calls = 0
            override fun read(samples: FloatArray) = if (calls++ == 0) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f)
            override fun close() = done()
        }
    }

    @Test
    fun runsTheWholePipelineAndClosesEveryModel() {
        val file = File.createTempFile("glaud", ".opus")
        try {
            OggOpusWriter(file).use { it.write(ShortArray(SAMPLE_RATE * 660) { i -> ((i % 50) * 100).toShort() }) } // 11 minutes
            val models = FakeModels()
            val progress = ArrayList<Float>()
            val transcript = Transcriber(models).transcribe(file, labelSpeakers = true) { progress += it }
            assertTrue(transcript.segments.sumOf { it.text.split(" ").size } in 55..110)
            assertEquals(listOf(0, 1), transcript.speakers.map { it.id })
            assertEquals(0, transcript.segments.first().speaker)
            assertEquals(1, transcript.segments.last().speaker)
            assertTrue(models.open.isEmpty())
            assertEquals(2, models.mostOpen)
            assertEquals(progress.sorted(), progress)
            assertEquals(1f, progress.last(), 0.01f)
        } finally {
            file.delete()
        }
    }

    /** Numbers every chunk it hears, by the pitch of the audio, so that repeats and holes show up. */
    private inner class CountingModels(private val stopAfter: Int = Int.MAX_VALUE, private val speakersFail: Boolean = false) : SpeechModels {
        var chunks = 0
        override fun recognizer() = object : Recognizer {
            override fun recognize(samples: FloatArray): List<Token> {
                if (chunks++ >= stopAfter) throw CancellationException("the next class starts")
                return (0 until samples.size / SAMPLE_RATE).map { Token(" w", it.toFloat()) }
            }
            override fun close() = Unit
        }
        override fun speechDetector() = object : SpeechDetector {
            override fun speechProbability(window: FloatArray) = 1f
            override fun close() = Unit
        }
        override fun turnDetector(): TurnDetector = if (speakersFail) throw OutOfMemoryError("too big") else FakeModels().turnDetector()
        override fun voiceprintReader() = FakeModels().voiceprintReader()
    }

    @Test
    fun carriesOnWhereItWasInterrupted() {
        val file = File.createTempFile("glaud", ".opus")
        val saved = File.createTempFile("glaud", ".partial")
        try {
            OggOpusWriter(file).use { it.write(ShortArray(SAMPLE_RATE * 300) { i -> ((i % 50) * 100).toShort() }) }
            val whole = CountingModels().also { Transcriber(it).transcribe(file, labelSpeakers = false) }
            val checkpoint = Checkpoint(saved).apply { clear() }
            var used = 0
            var transcript: Transcript? = null
            var attempts = 0
            while (transcript == null) {
                val models = CountingModels(stopAfter = 5)
                attempts++
                transcript = try {
                    Transcriber(models).transcribe(file, labelSpeakers = false, checkpoint)
                } catch (_: CancellationException) {
                    saved.appendText("{\"next\":99") // killed halfway through writing a line
                    used += models.chunks - 1
                    null
                } ?: continue
                used += models.chunks
            }
            assertTrue(attempts > 1)
            assertTrue(used in whole.chunks..whole.chunks + 1, "$used chunks instead of ${whole.chunks}")
            val seconds = transcript.segments.sumOf { it.text.split(" ").size }
            assertTrue(seconds in 280..300, "$seconds words from 300 seconds")
            assertEquals(transcript.segments.sortedBy { it.startMs }, transcript.segments)
            assertTrue(transcript.segments.last().endMs in 290_000..301_000)
        } finally {
            file.delete()
            saved.delete()
        }
    }

    @Test
    fun keepsTheTextWhenSpeakersCannotBeWorkedOut() {
        val file = File.createTempFile("glaud", ".opus")
        try {
            OggOpusWriter(file).use { it.write(ShortArray(SAMPLE_RATE * 60) { i -> ((i % 50) * 100).toShort() }) }
            val transcript = Transcriber(CountingModels(speakersFail = true)).transcribe(file, labelSpeakers = true)
            assertTrue(transcript.segments.isNotEmpty())
            assertEquals(Transcriber(CountingModels()).transcribe(file, labelSpeakers = false), transcript)
        } finally {
            file.delete()
        }
    }

    /** Hears another person in every block, however often it is opened. */
    private inner class BlockModels : SpeechModels by CountingModels() {
        var blocks = 0
        var opened = 0
        override fun recognizer() = CountingModels().recognizer().also { opened++ }
        override fun turnDetector() = object : TurnDetector {
            override fun turns(samples: FloatArray) = listOf(Turn(0, samples.size * 1000L / SAMPLE_RATE, 0)).also { blocks++ }
            override fun close() = Unit
        }
        override fun voiceprintReader() = object : VoiceprintReader {
            override fun read(samples: FloatArray) = FloatArray(8) { if (it == blocks) 1f else 0f }
            override fun close() = Unit
        }
    }

    @Test
    fun nothingIsDoneTwiceForTheSpeakers() {
        val file = File.createTempFile("glaud", ".opus")
        val saved = File.createTempFile("glaud", ".partial")
        try {
            OggOpusWriter(file).use { it.write(ShortArray(SAMPLE_RATE * 65) { i -> ((i % 50) * 100).toShort() }) }
            fun transcriber(models: SpeechModels) = Transcriber(models, blockSamples = SAMPLE_RATE * 20)
            val checkpoint = Checkpoint(saved).apply { clear() }
            val whole = transcriber(BlockModels()).transcribe(file, labelSpeakers = true)
            assertEquals(4, whole.speakers.size)

            val models = BlockModels()
            val text = transcriber(models).transcribe(file, labelSpeakers = false, checkpoint)
            assertEquals(text, transcriber(models).transcribe(file, labelSpeakers = false, checkpoint))
            assertFailsWith<CancellationException> {
                transcriber(models).transcribe(file, labelSpeakers = true, checkpoint) { if (models.blocks == 2) throw CancellationException("off the charger") }
            }
            assertEquals(whole, transcriber(models).transcribe(file, labelSpeakers = true, checkpoint))
            assertEquals(4, models.blocks)
            assertEquals(1, models.opened, "the words were complete")
        } finally {
            file.delete()
            saved.delete()
        }
    }

    @Test
    fun aContinuedRecordingKeepsItsWords() {
        val file = File.createTempFile("glaud", ".opus")
        val saved = File.createTempFile("glaud", ".partial")
        try {
            val sound = ShortArray(SAMPLE_RATE * 60) { i -> ((i % 50) * 100).toShort() }
            OggOpusWriter(file).use { it.write(sound) }
            val checkpoint = Checkpoint(saved).apply { clear() }
            val first = CountingModels().also { Transcriber(it).transcribe(file, labelSpeakers = false, checkpoint) }
            OggOpusWriter.append(file).use { it.write(sound) }
            val second = CountingModels()
            val transcript = Transcriber(second).transcribe(file, labelSpeakers = false, checkpoint)
            assertTrue(second.chunks <= first.chunks + 1, "${second.chunks} chunks for the second minute, ${first.chunks} for the first")
            assertTrue(transcript.segments.sumOf { it.text.split(" ").size } in 110..120)
            assertTrue(transcript.segments.last().endMs in 115_000..121_000)
        } finally {
            file.delete()
            saved.delete()
        }
    }
}
