package app.glaud.work

import app.glaud.calendar.Appointment
import app.glaud.calendar.whenText
import app.glaud.data.Recording
import app.glaud.data.Transcript
import app.glaud.prompt.Passage
import app.glaud.prompt.PassageSearch
import app.glaud.speech.Checkpoint
import app.glaud.store.Library
import java.io.File
import java.io.IOException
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class Step { Transcribe, Summarize }

/** Work in the queue for one recording. [progress] is null while it waits its turn. */
data class Job(val recordingId: String, val step: Step, val progress: Float? = null, internal val number: Int = 0)

/** Something new to read: a transcript or a summary. The [meeting] is one that people agreed on in it, for the user's calendar. */
class Finished(val recording: Recording, val step: Step, val meeting: Appointment? = null) {
    val message: String
        get() = (if (step == Step.Transcribe) "The transcript is ready." else "The summary is ready.") +
            meeting?.whenText?.let { " You agreed to meet on $it. Add that to your calendar?" }.orEmpty()
}

class Answer(val text: String, val sources: List<Passage>)

/** Writes a transcript, see [app.glaud.speech.Transcriber.transcribe]. Tests of the queue use one that needs no models. */
fun interface TranscriptWriter {
    fun write(audio: File, labelSpeakers: Boolean, checkpoint: Checkpoint, terms: List<String>, onText: (Transcript) -> Unit, onProgress: (Float) -> Unit): Transcript
}

/**
 * Works through the recordings, one at a time and with one model in memory. A running recording comes before everything
 * else, then transcripts, and local models get the time that is left. Nothing here ever changes or deletes the audio.
 */
class Processor(
    private val library: Library,
    private val recording: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val writer: TranscriptWriter,
    /** How long local models get to stop when they are told to. */
    private val patience: Duration = 5.seconds,
    /** A phone only writes a summary when someone taps for it. */
    private val isPhone: Boolean = false,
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

    init {
        scope.launch(Dispatchers.Default) {
            while (true) {
                combine(_jobs, answering) { jobs, answering -> next(jobs, answering) }.first { it != null }
                recording.first { !it }
                next(_jobs.value, answering.value)?.let { work(it) }
            }
        }
    }

    /** Transcripts first: everything else needs them, while a summary can take long or get stuck. */
    private fun next(jobs: List<Job>, answering: Boolean): Job? =
        jobs.firstOrNull { it.step == Step.Transcribe } ?: jobs.firstOrNull().takeIf { !answering }

    private fun newJob(recordingId: String, step: Step) = Job(recordingId, step, number = lastNumber.incrementAndGet())

    fun enqueue(recordingId: String, step: Step) {
        save { library.update(recordingId) { if (step == Step.Transcribe) it.copy(error = null) else it.copy(summaryError = null) } }
        _jobs.update { jobs ->
            val known = jobs.find { it.recordingId == recordingId }
            when {
                known == null -> jobs + newJob(recordingId, step)
                known.step == Step.Summarize && step == Step.Transcribe -> jobs - known + newJob(recordingId, step) // it has been continued
                else -> jobs
            }
        }
    }

    /** Stops the work for good. It is not picked up again by itself. */
    fun cancel(recordingId: String) {
        val job = _jobs.value.find { it.recordingId == recordingId }
        _jobs.update { jobs -> jobs.filterNot { it.recordingId == recordingId } }
        if (job != null) save { library.update(recordingId) { it.copy(attempts = if (job.step == Step.Transcribe) MAX_ATTEMPTS else 0) } }
    }

    private fun isWanted(job: Job) = _jobs.value.any { it.number == job.number }

    /** Notes about the work are nice to have. A full disk must not bring down the app, which may be recording. */
    private fun save(change: () -> Unit) {
        try {
            change()
        } catch (_: IOException) {
        }
    }

    private suspend fun work(job: Job) {
        val interrupted = combine(recording, _jobs, answering) { recording, jobs, answering -> recording || next(jobs, answering)?.number != job.number }
        val done = try {
            modelLock.withLock { unless(interrupted) { process(job) } } != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) { // includes OutOfMemoryError and missing native libraries
            val reason = e.message ?: e.toString()
            if (isWanted(job)) save {
                library.update(job.recordingId) { if (job.step == Step.Transcribe) it.copy(error = reason) else it.copy(summaryError = reason, attempts = 0) }
            }
            true
        }
        if (done) {
            val following = if (isWanted(job)) runCatching { followUp(job) }.getOrNull() else null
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

    private suspend fun process(job: Job) {
        val context = currentCoroutineContext()
        val progress = { done: Float ->
            context.ensureActive()
            setProgress(job, done)
        }
        progress(0f)
        when (job.step) {
            Step.Transcribe -> transcribe(job.recordingId, progress)
            Step.Summarize -> summarize(job.recordingId, progress)
        }
        library.get(job.recordingId)?.let { _finished.tryEmit(Finished(it, job.step)) }
    }

    private fun transcribe(id: String, progress: (Float) -> Unit) {
        val recording = library.get(id) ?: return
        if (recording.attempts >= MAX_ATTEMPTS) error("Transcribing kept stopping unexpectedly. The audio is safe. Send it to a chat app, or try again.")
        library.update(id) { it.copy(attempts = recording.attempts + 1) }
        val terms = if (recording.attempts < MAX_ATTEMPTS - 1) recording.terms else emptyList() // the last attempt goes without everything it can do without
        val old = library.writtenTranscript(id)
        val file = library.checkpointFile(id)
        var savedBytes = file.length()
        val transcript = writer.write(
            library.audioFile(id), library.settings.value.labelSpeakers, Checkpoint(file), terms,
            // If it is only written again because of other terms, the old one stays until everything is done.
            onText = { if (old == null || !recording.hasTermsAfter(old)) library.saveTranscript(id, it) },
        ) { done ->
            if (file.length() > savedBytes) { // it got further, so whatever stopped it before did not stop it now
                savedBytes = Long.MAX_VALUE
                save { library.update(id) { it.copy(attempts = 1) } }
            }
            progress(done)
        }
        library.finishTranscript(id, transcript.copy(terms = recording.terms), before = old)
        file.delete()
        library.update(id) { it.copy(attempts = 0) }
    }

    private suspend fun summarize(id: String, progress: (Float) -> Unit) {
        val models = localModels ?: error("This version of Glaud has no local models")
        val recording = library.get(id) ?: return
        val transcript = library.transcript(id) ?: error("There is no transcript to summarize yet")
        if (transcript.segments.isEmpty()) error("No speech was found in this recording")
        library.update(id) { it.copy(attempts = it.attempts + 1) } // so that it is picked up again if the app gets closed
        library.saveSummary(id, apart { models.summarize(recording, transcript, progress) })
        library.update(id) { it.copy(attempts = 0) }
    }

    /** A summary comes after a transcript, if one can be made here and the user wants it. */
    private fun followUp(job: Job): Job? {
        val recording = library.get(job.recordingId)?.takeIf { job.step == Step.Transcribe && it.error == null } ?: return null
        val wanted = !isPhone && library.settings.value.summarizeAutomatically && !recording.sendToComputer && localModels?.ready?.value == true
        return if (wanted && library.transcript(recording.id)?.segments?.isNotEmpty() == true) newJob(recording.id, Step.Summarize) else null
    }

    private fun setProgress(job: Job, progress: Float?) {
        val shown = progress?.let { (it * 100).toInt() / 100f }
        val current = _jobs.value.find { it.number == job.number } ?: return
        if (current.progress == shown) return
        _jobs.update { jobs -> jobs.map { if (it.number == job.number) it.copy(progress = shown) else it } }
    }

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
