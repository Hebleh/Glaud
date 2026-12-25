package app.glaud

import app.glaud.prompt.Passage
import app.glaud.speech.Checkpoint
import app.glaud.speech.Word
import app.glaud.store.Library
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class ProcessorTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val library = Library(root)
    private val isRecording = MutableStateFlow(false)
    private val transcriptions = AtomicInteger()
    private val capacity = MutableStateFlow(Capacity())
    private val transcript = Transcript(listOf(Segment(0, 1_000, "The cell makes energy.")))
    private val labelled = Transcript(listOf(Segment(0, 1_000, "The cell makes energy.", speaker = 0)), listOf(Speaker(0)))
    private val inPocket = Capacity.ofPhone(inFront = false, charging = false)
    private val onCharger = Capacity.ofPhone(inFront = false, charging = true)

    /** What the speech model does. Finishes at once unless a test needs it to do something else. */
    private var writer = TranscriptWriter { _, _, _, _, onProgress -> onProgress(0.5f); transcript }

    @AfterTest
    fun cleanUp() {
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    private fun processor(models: LocalModels? = null) = Processor(
        library, isRecording, scope,
        { audio, labelSpeakers, checkpoint, fast, onProgress ->
            transcriptions.incrementAndGet()
            writer.write(audio, labelSpeakers, checkpoint, fast, onProgress)
        },
        patience = 200.milliseconds,
        capacity,
    ) { models }

    /** Leaves its words behind for whoever adds the speakers, as the real one does. */
    private fun writeWords(checkpoint: Checkpoint) = transcript.also { checkpoint.addWords(16_000, listOf(Word("energy.", 0, 1_000))) }

    private fun newRecording() = library.create(RecordingKind.Class).id
    private suspend fun Processor.finishAll() = withTimeout(5.seconds) { jobs.first { it.isEmpty() } }
    private suspend fun waitForTranscript(id: String) = withTimeout(5.seconds) { library.items.first { items -> items.any { it.recording.id == id && it.hasTranscript } } }

    /** Keeps at it until it is allowed to finish. */
    private class SlowModels : FakeLocalModels() {
        val started = CompletableDeferred<Unit>()
        val mayFinish = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        override suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit): String {
            attempts.incrementAndGet()
            started.complete(Unit)
            mayFinish.await()
            return "A summary"
        }
    }

    @Test
    fun transcribesThenSummarizes() = runBlocking {
        val id = newRecording()
        val processor = processor(FakeLocalModels())
        val finished = async(Dispatchers.Unconfined) { listOf(processor.finished.first { it.step == Step.Transcribe }, processor.finished.first { it.step == Step.Summarize }) }
        processor.enqueue(id, Step.Transcribe)
        processor.finishAll()
        assertEquals("A summary", library.summary(id))
        assertEquals(0, library.get(id)?.attempts)
        assertEquals(listOf(id, id), withTimeout(5.seconds) { finished.await() }.map { it.recording.id })
        assertEquals("An answer [1]", processor.answer("What makes energy?").text)
    }

    @Test
    fun worksWithoutLocalModels() = runBlocking {
        val id = newRecording()
        val processor = processor()
        processor.enqueue(id, Step.Transcribe)
        processor.finishAll()
        assertEquals(transcript, library.transcript(id))
        assertNull(library.get(id)?.summaryError)
        assertFailsWith<IllegalStateException> { processor.answer("What makes energy?") }
        Unit
    }

    @Test
    fun summarizesOnlyIfThatIsWantedAndPossible() = runBlocking {
        val models = FakeLocalModels(ready = false)
        val processor = processor(models)
        val first = newRecording()
        processor.enqueue(first, Step.Transcribe)
        processor.finishAll()
        models.ready.value = true
        library.updateSettings { it.copy(summarizeAutomatically = false) }
        val second = newRecording()
        processor.enqueue(second, Step.Transcribe)
        processor.finishAll()
        assertNull(library.summary(first))
        assertNull(library.summary(second))
        processor.enqueue(second, Step.Summarize)
        processor.finishAll()
        assertEquals("A summary", library.summary(second))
    }

    @Test
    fun aTranscriptDoesNotWaitForSummaries() = runBlocking {
        val models = SlowModels()
        val processor = processor(models)
        val first = newRecording()
        processor.enqueue(first, Step.Transcribe)
        models.started.await()
        val second = newRecording()
        processor.enqueue(second, Step.Transcribe)
        waitForTranscript(second)
        assertNull(library.summary(first))
        models.mayFinish.complete(Unit)
        processor.finishAll()
        assertEquals("A summary", library.summary(first))
        assertEquals("A summary", library.summary(second))
        assertEquals(2, transcriptions.get(), "nothing is transcribed twice")
    }

    /** Nothing can be done about native code that hangs, except to go on without it. */
    @Test
    fun aSummaryThatHangsAndCannotBeStoppedIsLeftBehind() = runBlocking {
        val hanging = CompletableDeferred<Unit>()
        val processor = processor(object : FakeLocalModels() {
            override suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit): String {
                hanging.complete(Unit)
                val until = System.nanoTime() + 3_000_000_000
                while (System.nanoTime() < until) Thread.sleep(10)
                return "Too late"
            }
        })
        processor.enqueue(newRecording(), Step.Transcribe)
        hanging.await()
        val second = newRecording()
        processor.enqueue(second, Step.Transcribe)
        withTimeout(1.seconds) { library.items.first { items -> items.any { it.recording.id == second && it.hasTranscript } } }
        Unit
    }

    @Test
    fun aFailedSummaryLeavesTheTranscriptAlone() = runBlocking {
        val id = newRecording()
        val processor = processor(object : FakeLocalModels() {
            override suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit): String = throw UnsatisfiedLinkError("the engine is broken")
        })
        processor.enqueue(id, Step.Transcribe)
        processor.finishAll()
        assertEquals(transcript, library.transcript(id))
        assertNull(library.get(id)?.error, "nothing is wrong with the recording itself")
        assertEquals("the engine is broken", library.get(id)?.summaryError)
    }

    @Test
    fun recordingInterruptsATranscriptWhichStartsOverAfterwards() = runBlocking {
        val started = CompletableDeferred<Unit>()
        writer = TranscriptWriter { _, _, _, _, onProgress ->
            started.complete(Unit)
            repeat(100) { Thread.sleep(5); onProgress(it / 100f) }
            transcript
        }
        val id = newRecording()
        val processor = processor()
        processor.enqueue(id, Step.Transcribe)
        started.await()
        isRecording.value = true
        withTimeout(5.seconds) { processor.jobs.first { jobs -> jobs.single().progress == null } }
        delay(100)
        assertEquals(1, transcriptions.get())
        assertFalse(library.items.value.single().hasTranscript)
        isRecording.value = false
        processor.finishAll()
        assertEquals(2, transcriptions.get())
        assertTrue(library.items.value.single().hasTranscript)
    }

    @Test
    fun recordingInterruptsASummaryWithoutLosingTheTranscript() = runBlocking {
        val models = SlowModels()
        val id = newRecording()
        val processor = processor(models)
        processor.enqueue(id, Step.Transcribe)
        models.started.await()
        assertEquals(1, library.get(id)?.attempts, "so that it is picked up again if the app is closed now")
        isRecording.value = true
        withTimeout(5.seconds) { processor.jobs.first { jobs -> jobs.single().progress == null } }
        models.mayFinish.complete(Unit)
        delay(100)
        assertEquals(1, models.attempts.get())
        isRecording.value = false
        processor.finishAll()
        assertEquals("A summary", library.summary(id))
        assertEquals(1, transcriptions.get())
        assertEquals(0, library.get(id)?.attempts)
    }

    @Test
    fun aQuestionGoesBeforeASummaryAndARecordingBeforeAQuestion() = runBlocking {
        val models = object : FakeLocalModels() {
            val summarizing = CompletableDeferred<Unit>()
            val answering = CompletableDeferred<Unit>()
            override suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit): String {
                summarizing.complete(Unit)
                awaitCancellation()
            }
            override suspend fun answer(question: String, sources: List<Passage>, onText: (String) -> Unit): String {
                answering.complete(Unit)
                if ("quick" in question) return "An answer"
                awaitCancellation()
            }
        }
        val processor = processor(models)
        processor.enqueue(newRecording(), Step.Transcribe)
        models.summarizing.await()
        assertEquals("An answer", withTimeout(5.seconds) { processor.answer("quick: what makes energy?") }.text)
        val slow = async { runCatching { processor.answer("What makes energy?") } }
        delay(100)
        isRecording.value = true
        assertContains(withTimeout(5.seconds) { slow.await() }.exceptionOrNull()?.message.orEmpty(), "come first")
        assertContains(assertFailsWith<IllegalStateException> { processor.answer("What makes energy?") }.message.orEmpty(), "come first")
    }

    @Test
    fun aFailureIsReportedAndTheQueueMovesOn() = runBlocking {
        val processor = processor()
        val first = newRecording()
        val good = writer
        writer = TranscriptWriter { _, _, _, _, _ -> throw OutOfMemoryError("too big") }
        processor.enqueue(first, Step.Transcribe)
        processor.finishAll()
        assertEquals("too big", library.get(first)?.error)
        writer = good
        val second = newRecording()
        processor.enqueue(second, Step.Transcribe)
        processor.finishAll()
        assertEquals(transcript, library.transcript(second))
        processor.enqueue(first, Step.Transcribe)
        processor.finishAll()
        assertEquals(transcript, library.transcript(first))
        assertNull(library.get(first)?.error)
    }

    @Test
    fun aTranscriptThatKeepsCrashingIsGivenUpOn() = runBlocking {
        val id = newRecording()
        // Each crash takes the whole app with it, so only what is on disk counts.
        repeat(Processor.MAX_ATTEMPTS) { library.update(id) { it.copy(attempts = it.attempts + 1) } }
        val processor = processor()
        processor.enqueue(id, Step.Transcribe)
        processor.finishAll()
        assertEquals(0, transcriptions.get())
        assertContains(library.get(id)?.error.orEmpty(), "The audio is safe")
    }

    @Test
    fun theTextStaysAsItIsIfTheSpeakersCannotBeWorkedOut() = runBlocking {
        val id = newRecording()
        writer = TranscriptWriter { _, labelSpeakers, checkpoint, _, _ -> if (labelSpeakers) throw IOException("out of memory") else writeWords(checkpoint) }
        val processor = processor(FakeLocalModels())
        processor.enqueue(id, Step.Transcribe)
        processor.finishAll()
        assertEquals(transcript, library.transcript(id))
        assertNull(library.get(id)?.error)
        assertEquals("A summary", library.summary(id))
        assertFalse(library.unlabelledFile(id).exists(), "trying again whenever the app starts would only drain the battery")
    }

    @Test
    fun speakersThatKeepCrashingAreGivenUpOn() = runBlocking {
        val id = newRecording()
        library.saveTranscript(id, transcript)
        library.unlabelledFile(id).writeText("")
        library.update(id) { it.copy(attempts = Processor.MAX_ATTEMPTS) }
        val processor = processor(FakeLocalModels())
        processor.enqueue(id, Step.LabelSpeakers)
        processor.finishAll()
        assertEquals(0, transcriptions.get())
        assertEquals(transcript, library.transcript(id))
        assertEquals("A summary", library.summary(id), "the rest goes on")
        assertFalse(library.unlabelledFile(id).exists())
    }

    @Test
    fun inAPocketAPhoneOnlyWritesTheText() = runBlocking {
        capacity.value = inPocket
        writer = TranscriptWriter { _, labelSpeakers, checkpoint, fast, _ ->
            assertFalse(fast)
            if (labelSpeakers) labelled else writeWords(checkpoint)
        }
        val id = newRecording()
        val processor = processor(FakeLocalModels())
        val news = async(Dispatchers.Unconfined) { processor.finished.first() }
        processor.enqueue(id, Step.Transcribe)
        withTimeout(5.seconds) { processor.jobs.first { it.single().step == Step.LabelSpeakers } }
        assertEquals("The transcript is ready.", withTimeout(5.seconds) { news.await() }.message, "nobody has to wait for the rest")
        assertNull(processor.current, "nothing keeps the phone awake")
        delay(100)
        assertEquals(transcript, library.transcript(id))
        assertNull(library.summary(id))
        capacity.value = onCharger
        processor.finishAll()
        assertEquals(labelled, library.transcript(id))
        assertEquals("A summary", library.summary(id))
        assertFalse(library.unlabelledFile(id).exists())
    }

    @Test
    fun takingThePhoneOffTheChargerStopsTheRestUntilLater() = runBlocking {
        capacity.value = onCharger
        val started = CompletableDeferred<Unit>()
        writer = TranscriptWriter { _, labelSpeakers, checkpoint, _, onProgress ->
            if (!labelSpeakers) return@TranscriptWriter writeWords(checkpoint)
            if (started.complete(Unit)) while (true) { Thread.sleep(5); onProgress(0.5f) }
            labelled
        }
        val id = newRecording()
        val processor = processor()
        processor.enqueue(id, Step.Transcribe)
        started.await()
        capacity.value = inPocket
        withTimeout(5.seconds) { processor.jobs.first { it.single().progress == null } }
        delay(100)
        assertEquals(transcript, library.transcript(id))
        assertEquals(0, library.get(id)?.attempts, "nobody's fault")
        capacity.value = onCharger
        processor.finishAll()
        assertEquals(labelled, library.transcript(id))
    }

    @Test
    fun whatSomeoneAsksForDoesNotWait() = runBlocking {
        capacity.value = inPocket.copy(text = false)
        writer = TranscriptWriter { _, labelSpeakers, checkpoint, _, _ -> if (labelSpeakers) labelled else writeWords(checkpoint) }
        val id = newRecording()
        val processor = processor(FakeLocalModels())
        processor.enqueue(id, Step.Transcribe)
        delay(100)
        assertNull(library.transcript(id))
        for (step in Step.entries) {
            withTimeout(5.seconds) { processor.jobs.first { it.single().step == step } }
            assertNull(processor.current)
            processor.enqueue(id, step, asked = true)
        }
        processor.finishAll()
        assertEquals(labelled, library.transcript(id))
        assertEquals("A summary", library.summary(id))
    }

    @Test
    fun aSummaryThatIsAskedForComesRightAfterTheSpeakers() = runBlocking {
        capacity.value = inPocket
        library.updateSettings { it.copy(summarizeAutomatically = false) }
        writer = TranscriptWriter { _, labelSpeakers, checkpoint, _, _ -> if (labelSpeakers) labelled else writeWords(checkpoint) }
        val id = newRecording()
        val processor = processor(FakeLocalModels())
        processor.enqueue(id, Step.Transcribe)
        withTimeout(5.seconds) { processor.jobs.first { it.single().step == Step.LabelSpeakers } }
        processor.enqueue(id, Step.Summarize, asked = true)
        processor.finishAll()
        assertEquals(labelled, library.transcript(id))
        assertEquals("A summary", library.summary(id))
    }

    @Test
    fun pluggingInDoesNotInterruptWhatIsRunning() = runBlocking {
        capacity.value = inPocket
        writer = TranscriptWriter { _, labelSpeakers, checkpoint, _, _ -> if (labelSpeakers) labelled else writeWords(checkpoint) }
        val summaries = AtomicInteger()
        val mayFinish = CompletableDeferred<Unit>()
        val processor = processor(object : FakeLocalModels() {
            override suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit) = "A summary".also {
                summaries.incrementAndGet()
                mayFinish.await()
            }
        })
        val waiting = newRecording()
        processor.enqueue(waiting, Step.Transcribe)
        withTimeout(5.seconds) { processor.jobs.first { it.single().step == Step.LabelSpeakers } }
        val asked = newRecording()
        library.saveTranscript(asked, transcript)
        processor.enqueue(asked, Step.Summarize, asked = true)
        withTimeout(5.seconds) { while (summaries.get() == 0) delay(5) }
        capacity.value = onCharger
        delay(100)
        mayFinish.complete(Unit)
        processor.finishAll()
        assertEquals(2, summaries.get(), "one for each, and none twice")
        assertEquals(labelled, library.transcript(waiting))
    }

    @Test
    fun openingGlaudMakesTheTextFaster() = runBlocking {
        capacity.value = inPocket
        val started = CompletableDeferred<Unit>()
        writer = TranscriptWriter { _, _, _, fast, onProgress ->
            started.complete(Unit)
            while (!fast) { Thread.sleep(5); onProgress(0.5f) }
            transcript
        }
        val id = newRecording()
        val processor = processor()
        processor.enqueue(id, Step.Transcribe)
        started.await()
        capacity.value = inPocket.copy(inFront = true)
        processor.finishAll()
        assertEquals(transcript, library.transcript(id))
    }

    @Test
    fun onlyTheEndIsWrittenAfterContinuing() = runBlocking {
        capacity.value = inPocket
        val known = ArrayList<Int>()
        writer = TranscriptWriter { _, _, checkpoint, _, _ -> known += checkpoint.words().found.size; writeWords(checkpoint) }
        val id = newRecording()
        val processor = processor()
        repeat(2) {
            processor.enqueue(id, Step.Transcribe)
            withTimeout(5.seconds) { processor.jobs.first { it.single().step == Step.LabelSpeakers } }
        }
        assertEquals(listOf(0, 1), known)
        processor.cancel(id)
        assertFalse(library.unlabelledFile(id).exists(), "or else it would be picked up again")
    }

    @Test
    fun aPhoneHasItsOwnRules() {
        fun allowed(inFront: Boolean = false, charging: Boolean = false, batteryLow: Boolean = false, warm: Boolean = false, hot: Boolean = false) =
            Capacity.ofPhone(inFront, charging, batteryLow, warm, hot).let { it.text to it.extras }
        assertEquals(true to false, allowed())
        assertEquals(true to true, allowed(charging = true, batteryLow = true))
        assertEquals(false to false, allowed(batteryLow = true))
        assertEquals(true to false, allowed(charging = true, warm = true), "the text is little work")
        assertEquals(false to false, allowed(charging = true, hot = true))
        assertEquals(true to false, allowed(inFront = true, batteryLow = true, hot = true), "someone is waiting for the text")
    }

    @Test
    fun cancelledWorkIsNotPickedUpAgain() = runBlocking {
        val models = SlowModels()
        val id = newRecording()
        val processor = processor(models)
        processor.enqueue(id, Step.Transcribe)
        models.started.await()
        processor.cancel(id)
        processor.finishAll()
        assertEquals(0, library.get(id)?.attempts)
        assertNull(library.summary(id))
        assertNull(library.get(id)?.summaryError)
        processor.enqueue(id, Step.Transcribe)
        processor.cancel(id)
        assertEquals(Processor.MAX_ATTEMPTS, library.get(id)?.attempts)
    }
}
