package app.glaud

import app.glaud.prompt.Passage
import app.glaud.prompt.PassageSearch
import app.glaud.speech.Checkpoint
import app.glaud.store.Library
import app.glaud.store.Recording
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** In the order they are done. The text comes first and quickly, and the others take several times as long. */
enum class Step { Transcribe, LabelSpeakers, Summarize }

/** Work in the queue for one recording. [progress] is null while it waits its turn. */
data class Job(
    val recordingId: String,
    val step: Step,
    val progress: Float? = null,
    /** Someone pressed a button for it, so it does not wait until the device has more to spare. */
    val asked: Boolean = false,
    /** Someone asked for a summary as well. It comes as soon as this is done. */
    val summaryAsked: Boolean = false,
    internal val number: Int = 0,
)

/** Something new to read: a transcript or a summary. */
class Finished(val recording: Recording, val step: Step) {
    val message: String get() = if (step == Step.Summarize) "The summary is ready." else "The transcript is ready."
}

class Answer(val text: String, val sources: List<Passage>)

/** Writes a transcript, see [app.glaud.speech.Transcriber.transcribe]. Tests of the queue use one that needs no models. */
fun interface TranscriptWriter {
    /** [fast] if someone is waiting for it. If not, it should hardly be noticed. */
    fun write(audio: File, labelSpeakers: Boolean, checkpoint: Checkpoint, fast: Boolean, onProgress: (Float) -> Unit): Transcript
}

/**
 * Works through the recordings, one at a time and with one model in memory. A running recording comes before everything
 * else, then transcripts, and speakers and summaries get what the device has to spare after that, see [Capacity].
 * Nothing here ever changes or deletes the audio.
 */
class Processor(
    private val library: Library,
    private val recording: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val writer: TranscriptWriter,
    /** How long local models get to stop when they are told to. */
    private val patience: Duration = 5.seconds,
    val capacity: StateFlow<Capacity> = MutableStateFlow(Capacity()),
    findLocalModels: () -> LocalModels? = { null },
) {
    private val localModels by lazy(findLocalModels)

    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()

    private val _finished = MutableSharedFlow<Finished>(extraBufferCapacity = 64)
    val finished: Flow<Finished> get() = _finished

    /** Tells the jobs for one recording apart, because it can get a new one while its old one is still winding down. */
    private val lastNumber = AtomicInteger()

    /** Held by whatever has a model in memory. */
    private val modelLock = Mutex()

    /** Someone is waiting for an answer, so summaries make room. */
    private val answering = MutableStateFlow(false)

    /** A job that can go on now, and whether someone is waiting for it. */
    private class Turn(val job: Job, val fast: Boolean)

    private val nextTurn: Flow<Turn?> = combine(_jobs, answering, capacity, ::next)

    /** The job that is running, or that goes on as soon as a recording or a question is over. Null if there is nothing to do right now. */
    val current: Job? get() = next(_jobs.value, answering = false, capacity.value)?.job

    /** Whether [job] has to wait, either for a recording to end or until the device has more to spare. */
    fun isWaiting(job: Job): Boolean = recording.value || !capacity.value.allows(job)

    /** Whether there is a [current] job. */
    val isBusy: Flow<Boolean> = combine(_jobs, capacity) { jobs, capacity -> next(jobs, answering = false, capacity) != null }.distinctUntilChanged()

    init {
        scope.launch(Dispatchers.Default) {
            while (true) {
                nextTurn.first { it != null }
                recording.first { !it }
                next(_jobs.value, answering.value, capacity.value)?.let { work(it) }
            }
        }
    }

    /**
     * Transcripts first: everything else needs them, while a summary can take long or get stuck. Nothing else interrupts
     * what is running, because a summary would have to start over.
     */
    private fun next(jobs: List<Job>, answering: Boolean, capacity: Capacity): Turn? {
        val possible = jobs.filter { capacity.allows(it) && (it.step == Step.Transcribe || !answering) }
        val job = possible.minWithOrNull(compareBy({ it.step != Step.Transcribe }, { it.progress == null }, { !it.asked }, { it.step })) ?: return null
        // Summaries decide for themselves, because one that has to start over loses everything.
        return Turn(job, fast = capacity.inFront && (job.step == Step.Transcribe || job.step == Step.LabelSpeakers && job.asked))
    }

    private fun newJob(recordingId: String, step: Step, asked: Boolean = false) = Job(recordingId, step, asked = asked, number = lastNumber.incrementAndGet())

    /** [asked] if someone pressed a button for it. */
    fun enqueue(recordingId: String, step: Step, asked: Boolean = false) {
        save { library.update(recordingId) { if (step == Step.Summarize) it.copy(summaryError = null) else it.copy(error = null) } }
        _jobs.update { jobs ->
            val known = jobs.find { it.recordingId == recordingId }
            when {
                known == null -> jobs + newJob(recordingId, step, asked)
                known.step != Step.Transcribe && step == Step.Transcribe -> jobs - known + newJob(recordingId, step, asked) // it has been continued
                asked -> jobs.map { if (it.number == known.number) it.copy(asked = true, summaryAsked = it.summaryAsked || step > it.step && step == Step.Summarize) else it }
                else -> jobs
            }
        }
    }

    /** Stops the work for good. It is not picked up again by itself. */
    fun cancel(recordingId: String) {
        val job = _jobs.value.find { it.recordingId == recordingId }
        _jobs.update { jobs -> jobs.filterNot { it.recordingId == recordingId } }
        when (job?.step) {
            null -> Unit
            Step.LabelSpeakers -> giveUpOnSpeakers(recordingId)
            else -> save { library.update(recordingId) { it.copy(attempts = if (job.step == Step.Transcribe) MAX_ATTEMPTS else 0) } }
        }
    }

    /** The text is there, and that is what matters. */
    private fun giveUpOnSpeakers(id: String) {
        library.unlabelledFile(id).delete()
        save { library.update(id) { it.copy(attempts = 0) } }
    }

    private fun isWanted(job: Job) = latest(job) != null
    private fun latest(job: Job) = _jobs.value.find { it.number == job.number }

    /** Notes about the work are nice to have. A full disk must not bring down the app, which may be recording. */
    private fun save(change: () -> Unit) {
        try {
            change()
        } catch (_: IOException) {
        }
    }

    private suspend fun work(turn: Turn) {
        val job = turn.job
        val interrupted = combine(recording, nextTurn) { recording, next -> recording || next?.job?.number != job.number || next.fast != turn.fast }
        val done = try {
            modelLock.withLock { unless(interrupted) { process(job, turn.fast) } } != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) { // includes OutOfMemoryError and missing native libraries
            val reason = e.message ?: e.toString()
            if (isWanted(job)) when (job.step) {
                Step.Transcribe -> save { library.update(job.recordingId) { it.copy(error = reason) } }
                Step.LabelSpeakers -> giveUpOnSpeakers(job.recordingId)
                Step.Summarize -> save { library.update(job.recordingId) { it.copy(summaryError = reason, attempts = 0) } }
            }
            true
        }
        if (done) {
            val following = latest(job)?.let { runCatching { followUp(it) }.getOrNull() }
            _jobs.update { jobs -> jobs.mapNotNull { if (it.number == job.number) following else it } }
        } else {
            if (isWanted(job)) save { library.update(job.recordingId) { it.copy(attempts = 0) } } // nobody's fault
            setProgress(job, null)
        }
    }

    /** Runs [block], but stops it and returns null as soon as [interrupted] says so. */
    private suspend fun <T : Any> unless(interrupted: Flow<Boolean>, block: suspend () -> T): T? = coroutineScope {
        var stopped = false
        val work = async(Dispatchers.Default) { block() }
        val watch = launch {
            interrupted.first { it }
            stopped = true
            work.cancel()
        }
        try {
            work.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (stopped) null else throw IOException("It stopped halfway: ${e.message}", e)
        } finally {
            watch.cancel()
        }
    }

    /**
     * Runs something that uses a local model. That happens apart from the queue, so if it hangs or ignores being
     * cancelled, it is left behind after a moment instead of holding up the next transcript.
     */
    private suspend fun <T> apart(block: suspend () -> T): T {
        val work = scope.async(Dispatchers.IO) { block() }
        try {
            return work.await()
        } finally {
            work.cancel()
            withContext(NonCancellable) { withTimeoutOrNull(patience) { work.join() } }
        }
    }

    private suspend fun process(job: Job, fast: Boolean) {
        val context = currentCoroutineContext()
        val progress = { done: Float ->
            context.ensureActive()
            setProgress(job, done)
        }
        progress(0f)
        val isNews = when (job.step) {
            Step.Transcribe -> transcribe(job.recordingId, fast, progress)
            Step.LabelSpeakers -> labelSpeakers(job.recordingId, fast, progress)
            Step.Summarize -> summarize(job.recordingId, progress)
        }
        if (isNews) library.get(job.recordingId)?.let { _finished.tryEmit(Finished(it, job.step)) }
    }

    /** Writes the plain text. Returns whether there is something new to read. */
    private fun transcribe(id: String, fast: Boolean, progress: (Float) -> Unit): Boolean {
        val attempts = library.get(id)?.attempts ?: return false
        if (attempts >= MAX_ATTEMPTS) error("Transcribing kept stopping unexpectedly. The audio is safe. Send it to a chat app, or try again.")
        val unfinished = library.checkpointFile(id)
        val unlabelled = library.unlabelledFile(id)
        if (!unfinished.exists() && unlabelled.exists()) move(unlabelled, unfinished) // continued since, so only the end is missing
        val before = library.transcript(id)
        val text = write(id, attempts, labelSpeakers = false, unfinished, fast, progress)
        library.saveTranscript(id, text)
        if (library.settings.value.labelSpeakers && text.segments.isNotEmpty()) move(unfinished, unlabelled) else unfinished.delete()
        library.update(id) { it.copy(attempts = 0) }
        return text != before
    }

    /** Adds who said what to the text, unless that has brought the app down before. */
    private fun labelSpeakers(id: String, fast: Boolean, progress: (Float) -> Unit): Boolean {
        val attempts = library.get(id)?.attempts ?: return false
        if (attempts < MAX_ATTEMPTS && library.settings.value.labelSpeakers) {
            library.saveTranscript(id, write(id, attempts, labelSpeakers = true, library.unlabelledFile(id), fast, progress))
        }
        giveUpOnSpeakers(id) // nothing is left to do
        return false // the words are the same
    }

    private fun write(id: String, attempts: Int, labelSpeakers: Boolean, checkpoint: File, fast: Boolean, progress: (Float) -> Unit): Transcript {
        library.update(id) { it.copy(attempts = attempts + 1) }
        var savedBytes = checkpoint.length()
        return writer.write(library.audioFile(id), labelSpeakers, Checkpoint(checkpoint), fast) { done ->
            if (checkpoint.length() > savedBytes) { // it got further, so whatever stopped it before did not stop it now
                savedBytes = Long.MAX_VALUE
                save { library.update(id) { it.copy(attempts = 1) } }
            }
            progress(done)
        }
    }

    private fun move(from: File, to: File) = save { Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING) }

    private suspend fun summarize(id: String, progress: (Float) -> Unit): Boolean {
        val models = localModels ?: error("This version of Glaud has no local models")
        val recording = library.get(id) ?: return false
        val transcript = library.transcript(id) ?: error("There is no transcript to summarize yet")
        if (transcript.segments.isEmpty()) error("No speech was found in this recording")
        library.update(id) { it.copy(attempts = it.attempts + 1) } // so that it is picked up again if the app gets closed
        library.saveSummary(id, apart { models.summarize(recording, transcript, progress) })
        library.update(id) { it.copy(attempts = 0) }
        return true
    }

    /** After the text come the speakers and then a summary, if they can be made here and the user wants them. */
    private fun followUp(job: Job): Job? {
        val recording = library.get(job.recordingId)?.takeIf { job.step != Step.Summarize && it.error == null } ?: return null
        if (job.step == Step.Transcribe && library.unlabelledFile(recording.id).exists()) {
            return newJob(recording.id, Step.LabelSpeakers, job.summaryAsked).copy(summaryAsked = job.summaryAsked)
        }
        val wanted = job.summaryAsked || library.settings.value.summarizeAutomatically && !recording.sendToComputer
        val possible = localModels?.ready?.value == true && library.transcript(recording.id)?.segments?.isNotEmpty() == true
        return if (wanted && possible) newJob(recording.id, Step.Summarize, job.summaryAsked) else null
    }

    private fun setProgress(job: Job, progress: Float?) =
        _jobs.update { jobs -> jobs.map { if (it.number == job.number) it.copy(progress = progress) else it } }

    /** Answers a question from the transcripts with a local model. A recording or a new transcript cuts it short. */
    suspend fun answer(question: String, onText: (String) -> Unit = {}): Answer {
        val models = localModels ?: error("This version of Glaud has no local models")
        val sources = PassageSearch.over(library).find(question)
        if (sources.isEmpty()) return Answer("Nothing in your transcripts matches that question.", emptyList())
        val needed = combine(recording, _jobs) { recording, jobs -> recording || jobs.any { it.step == Step.Transcribe } }
        val busy = "Recordings and transcripts come first. Ask again when they are done, or ask in a chat app."
        check(!needed.first()) { busy }
        answering.value = true
        try {
            val text = modelLock.withLock { unless(needed) { apart { models.answer(question, sources, onText) } } }
            return Answer(text ?: error(busy), sources)
        } finally {
            answering.value = false
        }
    }

    companion object {
        const val MAX_ATTEMPTS = 3
    }
}
