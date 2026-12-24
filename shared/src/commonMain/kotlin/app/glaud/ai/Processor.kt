package app.glaud.ai

import app.glaud.Transcript
import app.glaud.ai.local.Device
import app.glaud.ai.local.LlamaServer
import app.glaud.speech.Checkpoint
import app.glaud.speech.Transcriber
import app.glaud.speech.sherpaModels
import app.glaud.store.Library
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class Step { Transcribe, Summarize }

/** Work in the queue for one recording. [progress] is null while it waits its turn. */
data class Job(val recordingId: String, val steps: List<Step>, val progress: Float? = null, internal val number: Int = 0)

/** The heavy lifting, separated so the queue can be tested without models. */
interface Engines {
    /** See [Transcriber.transcribe]. */
    fun transcribe(audio: File, labelSpeakers: Boolean, checkpoint: Checkpoint, onText: (Transcript) -> Unit, onProgress: (Float) -> Unit): Transcript

    /** Opens a model that can take in about [textTokens] and answer. If that is too much for it, it has less room than asked for. */
    suspend fun openLanguageModel(textTokens: Int): LanguageModel
}

class LocalEngines(private val library: Library, private val models: ModelStore, private val device: Device) : Engines {
    private val llama = LlamaServer(device.llama, device.threads)

    override fun transcribe(audio: File, labelSpeakers: Boolean, checkpoint: Checkpoint, onText: (Transcript) -> Unit, onProgress: (Float) -> Unit): Transcript {
        check(models.isReady(ModelCatalog.speech.id)) { "Download the speech model in Settings first" }
        return Transcriber(sherpaModels(models.dir, device.threads), library.voices.value)
            .transcribe(audio, labelSpeakers, checkpoint, onText, onProgress)
    }

    /** The user's own server if there is one, and the model on this device while that cannot be reached. */
    override suspend fun openLanguageModel(textTokens: Int): LanguageModel {
        val model = device.localModel
        val ready = models.isReady(model.files.id)
        library.settings.value.ownServer?.let { own ->
            try {
                return withContext(Dispatchers.IO) { OwnServers.open(own) }
            } catch (e: IOException) {
                if (!ready) throw e
            }
        }
        check(ready) { "Download the summary model in Settings first, or send this to a chat app" }
        return llama.open(models.file(model.files), model, model.contextFor(textTokens + Summarizer.PROMPT_TOKENS + Summarizer.ANSWER_TOKENS))
    }
}

/**
 * Transcribes and summarizes one recording at a time. Everything stops while a recording is running and carries on
 * afterwards. Nothing here ever changes or deletes the audio.
 */
class Processor(
    private val library: Library,
    private val engines: Engines,
    private val recording: StateFlow<Boolean>,
    scope: CoroutineScope,
) {
    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()

    /** Only one model may be in memory at a time. */
    private val modelLock = Mutex()

    /** A recording can get a new job while its cancelled one is still winding down. */
    private val lastNumber = AtomicInteger()

    init {
        scope.launch(Dispatchers.Default) {
            while (true) work(_jobs.first { it.isNotEmpty() }.first())
        }
    }

    fun enqueue(recordingId: String, vararg steps: Step) {
        save { library.update(recordingId) { it.copy(error = null) } }
        val job = Job(recordingId, steps.toList(), number = lastNumber.incrementAndGet())
        _jobs.update { jobs -> if (jobs.any { it.recordingId == recordingId }) jobs else jobs + job }
    }

    /** Stops the work for good. It is not picked up again by itself. */
    fun cancel(recordingId: String) {
        _jobs.update { jobs -> jobs.filterNot { it.recordingId == recordingId } }
        save { library.update(recordingId) { it.copy(attempts = MAX_ATTEMPTS) } }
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
        recording.first { !it }
        val finished = try {
            modelLock.withLock { runUnlessInterrupted(job) { process(job) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) { // includes OutOfMemoryError and missing native libraries
            if (isWanted(job)) save { library.update(job.recordingId) { it.copy(error = e.message ?: e.toString()) } }
            true
        }
        if (finished) {
            _jobs.update { jobs -> jobs.filterNot { it.number == job.number } }
        } else {
            save { library.update(job.recordingId) { it.copy(attempts = 0) } } // interrupted by a recording, which is nobody's fault
            setProgress(job, null)
        }
    }

    /** Returns false if it had to stop because a recording started. */
    private suspend fun runUnlessInterrupted(job: Job, block: suspend () -> Unit): Boolean = coroutineScope {
        val work = async(Dispatchers.Default) { block() }
        val recordingWatch = launch { recording.first { it }; work.cancel() }
        val cancelWatch = launch { _jobs.first { jobs -> jobs.none { it.number == job.number } }; work.cancel() }
        try {
            work.await()
            true
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            !recording.value
        } finally {
            recordingWatch.cancel()
            cancelWatch.cancel()
        }
    }

    private suspend fun process(job: Job) {
        val id = job.recordingId
        val context = currentCoroutineContext()
        val total = job.steps.size
        for ((index, step) in job.steps.withIndex()) {
            val progress = { done: Float ->
                context.ensureActive()
                setProgress(job, (index + done) / total)
            }
            progress(0f)
            when (step) {
                Step.Transcribe -> transcribe(id, progress)
                Step.Summarize -> {
                    val transcript = library.transcript(id) ?: error("There is no transcript to summarize yet")
                    val recording = library.get(id) ?: return
                    if (transcript.segments.isEmpty()) error("No speech was found in this recording")
                    engines.openLanguageModel(Summarizer.estimateTokens(transcript.toText())).use { model ->
                        library.saveSummary(id, Summarizer(model).summarize(recording, transcript, progress))
                    }
                }
            }
        }
    }

    private fun transcribe(id: String, progress: (Float) -> Unit) {
        val attempts = library.get(id)?.attempts ?: return
        if (attempts >= MAX_ATTEMPTS) error("Transcribing kept stopping unexpectedly. The audio is safe. Send it to a chat app, or try again.")
        library.update(id) { it.copy(attempts = attempts + 1) }
        val file = library.checkpointFile(id)
        var savedBytes = file.length()
        val transcript = engines.transcribe(
            library.audioFile(id),
            labelSpeakers = library.settings.value.labelSpeakers && attempts < MAX_ATTEMPTS - 1, // the last try keeps it simple
            Checkpoint(file),
            onText = { library.saveTranscript(id, it) },
            onProgress = { done ->
                if (file.length() > savedBytes) { // it got further, so whatever stopped it before did not stop it now
                    savedBytes = Long.MAX_VALUE
                    save { library.update(id) { it.copy(attempts = 1) } }
                }
                progress(done)
            },
        )
        library.saveTranscript(id, transcript)
        file.delete()
        library.update(id) { it.copy(attempts = 0) }
    }

    private fun setProgress(job: Job, progress: Float?) =
        _jobs.update { jobs -> jobs.map { if (it.number == job.number) it.copy(progress = progress) else it } }

    /** Answers a question from the transcripts, using the on-device model. */
    suspend fun answer(question: String, onlyRecording: String? = null, onText: (String) -> Unit = {}): Answer {
        val sources = PassageSearch.over(library, onlyRecording).find(question)
        if (sources.isEmpty()) return Answer("Nothing in your transcripts matches that question.", emptyList())
        check(!recording.value) { "Questions are paused while recording" }
        return modelLock.withLock {
            val prompt = buildQuestionPrompt(question, sources)
            engines.openLanguageModel(Summarizer.estimateTokens(prompt)).use { model ->
                Answer(plainFormulas(model.generate(prompt, maxTokens = 600, onText = { onText(plainFormulas(it)) })), sources)
            }
        }
    }

    companion object {
        const val MAX_ATTEMPTS = 3
    }
}
