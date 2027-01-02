package app.glaud.speech

import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.data.KnownVoice
import app.glaud.data.Transcript
import app.glaud.data.recognize
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    fun aBreakBeginsANewParagraph() {
        val w = words(Triple("the", 0, 200), Triple("mitochon", 300, 1_000), Triple("so", 1_000, 1_200), Triple("remember", 1_300, 1_700)).map { it to null }
        assertEquals(listOf("the mitochon so remember"), buildSegments(w).map { it.text })
        for (at in listOf(990L, 1_000L)) assertEquals(listOf("the mitochon", "so remember"), buildSegments(w, breaks = listOf(0, at, 5_000)).map { it.text })
    }

    @Test
    fun removesSpeakerFlicker() {
        val w = (0 until 7).map { Word("w$it", it * 100L, it * 100L + 90) }
        val smoothed = smooth(w.zip(listOf(0, 0, 0, 1, 0, 0, 0)))
        assertEquals(List(7) { 0 }, smoothed.map { it.second })
    }

    @Test
    fun everyStretchOfSpeechIsHeardOnceAndInFull() {
        val audio = File.createTempFile("glaud-voices", ".opus")
        val saved = File.createTempFile("glaud-voices", ".partial").apply { delete() }
        try {
            // Someone with a low voice, someone with a high one, and a cough.
            fun voice(hertz: Int, seconds: Double) = ShortArray((SAMPLE_RATE * seconds).toInt()) { (8_000 * sin(2 * PI * hertz * it / SAMPLE_RATE)).toInt().toShort() }
            OggOpusWriter(audio).use { it.write(voice(200, 6.5)); it.write(voice(1_000, 5.5)) }
            val low = List(5) { Word("low", it * 1_000L, it * 1_000L + 1_000) }
            val high = List(3) { Word("high", it * 1_000L + 7_500, it * 1_000L + 8_500) }
            Checkpoint(saved).add(12L * SAMPLE_RATE, low + high + Word("cough", 11_500, 11_600))
            val heard = ArrayList<Int>()
            val models = object : SpeechModels {
                override fun recognizer(): Recognizer = error("the words are there already")
                override fun speechDetector(): SpeechDetector = error("the words are there already")
                override fun voiceprintReader() = object : VoiceprintReader {
                    override fun read(samples: FloatArray): FloatArray {
                        heard += samples.size
                        val crossings = (1 until samples.size).count { samples[it] < 0 != samples[it - 1] < 0 }
                        return if (samples.size < SAMPLE_RATE) floatArrayOf(Float.NaN, 1f) else if (crossings < samples.size / 20) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f)
                    }
                    override fun close() = Unit
                }
            }
            val transcript = Transcriber(models).transcribe(audio, labelSpeakers = true, Checkpoint(saved))
            assertEquals(listOf(4_000, 1_000, 3_000, 100).map { it * SAMPLE_RATE / 1000 }, heard)
            assertEquals(listOf(0 to "low low low low low", 1 to "high high high cough"), transcript.segments.map { it.speaker to it.text })
        } finally {
            audio.delete()
            saved.delete()
        }
    }

    @Test
    fun linksVoicesAcrossStretches() {
        val linker = SpeakerLinker(emptyList())
        linker.add(floatArrayOf(0f, 1f, 0f), 8_000) // a student's question
        linker.add(floatArrayOf(1f, 0f, 0f), 60_000)
        linker.add(floatArrayOf(0f, 0f, 1f), 400) // a cough
        linker.add(floatArrayOf(0.95f, 0.2f, 0f), 50_000) // the professor again
        val linked = linker.link()
        val (student, professor, cough, professorAgain) = linked.speakerOf
        assertEquals(professor, professorAgain)
        assertNull(cough)
        assertEquals(setOf(professor, student), linked.speakers.map { it.id }.toSet())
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
        assertTrue(linked.speakerOf[3] !in linked.speakerOf.take(3))
    }

    @Test
    fun onePersonWhoWasTakenForTwoIsOneInTheEnd() {
        fun at(degrees: Int) = (degrees * PI / 180).let { floatArrayOf(cos(it).toFloat(), sin(it).toFloat()) }
        val linker = SpeakerLinker(emptyList())
        linker.add(at(0), 40_000)
        linker.add(at(61), 39_000) // too different from the first to be the same person
        linker.add(at(25), 38_000) // but these are between the two
        linker.add(at(37), 37_000)
        val linked = linker.link()
        assertEquals(1, linked.speakers.size)
        assertEquals(1, linked.speakerOf.distinct().size)
    }

    @Test
    fun speechIsCutAtPausesAndAfterAFewSeconds() {
        val chat = cutSpeech(words(Triple("a", 0, 1_000), Triple("b", 1_200, 2_000), Triple("c", 2_500, 3_000)))
        assertEquals(listOf(listOf("a", "b"), listOf("c")), chat.map { stretch -> stretch.map { it.text } })
        val speech = List(30) { Word("w$it", it * 400L, it * 400L + 400) }
        val cut = cutSpeech(speech)
        assertEquals(speech, cut.flatten())
        assertEquals(listOf(4_000L, 4_000L, 4_000L), cut.map { it.last().endMs - it.first().startMs })
    }

    @Test
    fun wordsAreReusedAndSpeakersStartAgain() {
        val audio = File.createTempFile("glaud-names", ".opus")
        val saved = File.createTempFile("glaud-names", ".partial")
        try {
            OggOpusWriter(audio).use { it.write(ShortArray(SAMPLE_RATE * 3) { 100 }) }
            val checkpoint = Checkpoint(saved).apply {
                saved.delete()
                add(3L * SAMPLE_RATE, words(Triple("hello", 0, 1_000), Triple("again", 2_000, 3_000)))
            }
            var recognitions = 0
            var prints = 0
            val models = object : SpeechModels {
                override fun recognizer(): Recognizer {
                    recognitions++
                    error("the saved words must be reused")
                }
                override fun speechDetector(): SpeechDetector = error("the saved words must be reused")
                override fun voiceprintReader() = object : VoiceprintReader {
                    override fun read(samples: FloatArray): FloatArray {
                        prints++
                        return floatArrayOf(1f, 0f)
                    }
                    override fun close() = Unit
                }
            }
            val known = listOf(KnownVoice("Dr. Lee", listOf(1f, 0f)))
            val first = Transcriber(models, known).transcribe(audio, labelSpeakers = true, checkpoint = checkpoint)
            val second = Transcriber(models, known).transcribe(audio, labelSpeakers = true, checkpoint = checkpoint)
            assertEquals(listOf("Dr. Lee", "Dr. Lee"), listOf(first, second).map { it.recognize(known).speakers.single().name })
            assertEquals(0, recognitions)
            assertEquals(4, prints, "both stretches start over without saving voices")
        } finally {
            audio.delete()
            saved.delete()
        }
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
            assertTrue(transcript.speakers.isNotEmpty())
            assertEquals(0, transcript.segments.first().speaker)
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
        override fun voiceprintReader(): VoiceprintReader = if (speakersFail) throw OutOfMemoryError("too big") else FakeModels().voiceprintReader()
    }

    /** Another device went on, and it was much farther away. */
    @Test
    fun aQuietDeviceIsHeardAtOnceAfterALoudOne() {
        val file = File.createTempFile("glaud-quiet", ".opus")
        try {
            fun talk(seconds: Int, loudness: Int) = ShortArray(seconds * SAMPLE_RATE) {
                val word = if (it / (SAMPLE_RATE / 2) % 2 == 0) loudness * sin(2 * PI * 300 * it / SAMPLE_RATE) else 0.0
                (word + Random.nextInt(-4, 5)).toInt().toShort()
            }
            OggOpusWriter(file).use { it.write(talk(20, 12_000)); it.write(talk(20, 150)) }
            val loudness = ArrayList<Float>()
            val models = object : SpeechModels by FakeModels() {
                override fun speechDetector() = object : SpeechDetector {
                    override fun speechProbability(window: FloatArray) = 0f.also { loudness += window.max() }
                    override fun close() = Unit
                }
            }
            Transcriber(models, breaks = listOf(20_000)).transcribe(file, labelSpeakers = false)
            val afterwards = loudness.drop(21 * SAMPLE_RATE / SpeechChunker.WINDOW).take(SAMPLE_RATE / SpeechChunker.WINDOW)
            assertTrue(afterwards.max() > 0.05f, "a second later it is at ${afterwards.max()}")
        } finally {
            file.delete()
        }
    }

    @Test
    fun carriesOnWhereItWasInterrupted() {
        val file = File.createTempFile("glaud", ".opus")
        val saved = File.createTempFile("glaud", ".partial")
        try {
            OggOpusWriter(file).use { it.write(ShortArray(SAMPLE_RATE * 300) { i -> ((i % 50) * 100).toShort() }) }
            val whole = CountingModels().also { Transcriber(it).transcribe(file, labelSpeakers = false) }
            val checkpoint = Checkpoint(saved).apply { saved.delete() }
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

    private fun corrected(first: String, second: String, vararg terms: String): String {
        fun said(text: String) = text.split(" ").mapIndexed { i, word -> Word(word, i * 300L, i * 300L + 300) }
        val result = takeTerms(said(first), said(second), terms.toList())
        assertEquals(result.sortedBy { it.startMs }, result)
        assertTrue(result.last().endMs <= said(first).last().endMs)
        return result.joinToString(" ") { it.text }
    }

    /** All of these are things that the speech model really wrote, first as usual and then listening for the terms. */
    @Test
    fun termsAreCorrectedAndNothingElseIs() {
        assertEquals("Professor Cima will explain.", corrected("Professor Seema will explain.", "Professor Cima will explain.", "Cima"))
        assertEquals("Tell Siobhan Nguyen and copy Hebleh today.", corrected("Tell Shivonwin and copy Hebler today.", "Tell Siobhan Nguyen and copy Hebleh today.", "Hebleh", "Siobhan Nguyen"))
        assertEquals("The Michaelis-Menten constant", corrected("The Machilus Menton constant", "The Michaelis-Menten constant", "Michaelis Menten"))
        assertEquals("cytoplasm of cells", corrected("cytoplasm of cells", "cytopasm of cells", "Cima"), "garbled another word")
        val whole = "The Hagen-Poise Yuel equation gives the flow through a thin pipe."
        assertEquals(whole, corrected(whole, "The Hagen Poiseuille.", "Hagen Poiseuille"), "skipped the rest of the sentence")
        assertEquals("a cat", corrected("a cat", "a Cima Cima Cima Cima Cima cat", "Cima"), "made something up")
        assertEquals("Professor Seema", corrected("Professor Seema", "Professor Cimarron", "Cima"), "part of a word")
        val sentence = "We can see more of the cells if we use the better microscope tomorrow."
        assertEquals(sentence, corrected(sentence, List(6) { "microtubule" }.joinToString(" "), "microtubule"), "wrote a term again and again")
        assertEquals("this point is stable.", corrected("this point is stable.", "this photolysis glycolysis stroma", "photolysis", "glycolysis", "stroma"), "wrote several terms in a row")
        assertEquals(emptyList(), takeTerms(emptyList(), listOf(Word("Cima", 0, 300)), listOf("Cima")))
    }

    /** Hears one word every second. */
    private class ListeningModels(private val listening: (Int) -> List<Token>) : SpeechModels {
        private fun hearing(what: (Int) -> List<Token>) = object : Recognizer {
            override fun recognize(samples: FloatArray) = what(samples.size / SAMPLE_RATE)
            override fun close() = Unit
        }
        override fun recognizer() = hearing { seconds -> List(seconds) { Token(" seema", it.toFloat()) } }
        override fun recognizer(terms: List<String>) = hearing(listening)
        override fun speechDetector() = object : SpeechDetector {
            override fun speechProbability(window: FloatArray) = 1f
            override fun close() = Unit
        }
        override fun voiceprintReader(): VoiceprintReader = error("not asked for")
    }

    @Test
    fun aSecondLookCanOnlyImproveTheText() {
        val file = File.createTempFile("glaud", ".opus")
        try {
            OggOpusWriter(file).use { it.write(ShortArray(SAMPLE_RATE * 60) { i -> ((i % 50) * 100).toShort() }) }
            var early = ""
            val progress = ArrayList<Float>()
            fun textWith(listening: (Int) -> List<Token>) = Transcriber(ListeningModels(listening))
                .transcribe(file, labelSpeakers = false, terms = listOf("Cima"), onText = { early = it.plain() }) { progress += it }.plain()
            val better = textWith { seconds -> List(seconds) { Token(if (it % 5 == 2) " Cima" else " seema", it.toFloat()) } }
            assertFalse("Cima" in early)
            assertTrue(Regex("Cima").findAll(better).count() in 10..12, better)
            assertEquals(early, better.replace("Cima", "seema"), "every other word is still there")
            assertEquals(progress.sorted(), progress)
            assertEquals(1f, progress.last(), 0.01f)
            assertEquals(early, textWith { throw OutOfMemoryError("too big") })
            assertEquals(early, textWith { emptyList() })
        } finally {
            file.delete()
        }
    }

    private fun Transcript.plain() = segments.joinToString(" ") { it.text }

    @Test
    fun keepsTheTextWhenSpeakersCannotBeWorkedOut() {
        val file = File.createTempFile("glaud", ".opus")
        try {
            OggOpusWriter(file).use { it.write(ShortArray(SAMPLE_RATE * 60) { i -> ((i % 50) * 100).toShort() }) }
            var early: Transcript? = null
            val transcript = Transcriber(CountingModels(speakersFail = true)).transcribe(file, labelSpeakers = true, onText = { early = it })
            assertTrue(transcript.segments.isNotEmpty())
            assertEquals(early, transcript)
        } finally {
            file.delete()
        }
    }
}
