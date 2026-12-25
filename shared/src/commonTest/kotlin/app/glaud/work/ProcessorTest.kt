package app.glaud.work

import app.glaud.data.Segment
import app.glaud.data.Transcript
import app.glaud.prompt.Passage
import app.glaud.store.Library
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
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
    private val transcript = Transcript(listOf(Segment(0, 1_000, "The cell makes energy.")))

    /** What the speech model does. Finishes at once unless a test needs it to do something else. */
    private var writer = TranscriptWriter { _, _, _, _, onProgress -> onProgress(0.5f); transcript }

    @AfterTest
    fun cleanUp() {
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    private fun processor(models: LocalModels? = null) = Processor(
        library, isRecording, scope,
        { audio, labelSpeakers, checkpoint, onText, onProgress ->
            transcriptions.incrementAndGet()
            writer.write(audio, labelSpeakers, checkpoint, onText, onProgress)
        },
        patience = 200.milliseconds,
    ) { models }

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
    fun rawTextIsSavedEvenIfTheRestFails() = runBlocking {
        val id = newRecording()
        writer = TranscriptWriter { _, _, _, onText, _ ->
            onText(transcript)
            throw IOException("the phone ran out of memory")
        }
        val processor = processor(FakeLocalModels())
        processor.enqueue(id, Step.Transcribe)
        processor.finishAll()
        assertEquals(transcript, library.transcript(id))
        assertContains(library.get(id)?.error.orEmpty(), "ran out of memory")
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
