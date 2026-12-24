package app.glaud.ai

import app.glaud.Transcript
import app.glaud.speech.Checkpoint
import app.glaud.speech.Transcriber
import app.glaud.speech.sherpaModels
import app.glaud.store.Library
import java.io.File
import java.io.IOException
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

enum class Step { Transcribe, Summarize }

/** Work in the queue for one recording. [progress] is null while it waits its turn. */
data class Job(val recordingId: String, val steps: List<Step>, val progress: Float? = null)

/** How hard this device should work. */
class Workload(val threads: Int, val contextTokens: Int, val allowGpu: Boolean = true)

/** The heavy lifting, separated so the queue can be tested without models. */
interface Engines {
    /** See [Transcriber.transcribe]. */
    fun transcribe(audio: File, labelSpeakers: Boolean, checkpoint: Checkpoint, onText: (Transcript) -> Unit, onProgress: (Float) -> Unit): Transcript
    fun openLanguageModel(): LanguageModel
}

class LocalEngines(private val library: Library, private val models: ModelStore, private val workload: Workload) : Engines {
    override fun transcribe(audio: File, labelSpeakers: Boolean, checkpoint: Checkpoint, onText: (Transcript) -> Unit, onProgress: (Float) -> Unit): Transcript {
        check(models.isReady(ModelCatalog.speech.id)) { "Download the speech model in Settings first" }
        return Transcriber(sherpaModels(models.dir, workload.threads), library.voices.value)
            .transcribe(audio, labelSpeakers, checkpoint, onText, onProgress)
    }

    override fun openLanguageModel(): LanguageModel {
        val model = readyLanguageModel(library, models)
        checkNotNull(model) { "Download a summary model in Settings first, or send this to a chat app" }
        return LiteRtModel.open(models.file(model), workload.contextTokens, workload.threads, workload.allowGpu)
    }
}

/** The chosen summary model if it is downloaded, otherwise any that is. */
fun readyLanguageModel(library: Library, models: ModelStore): ModelPackage? =
    ModelCatalog.languageModels.filter { models.isReady(it.id) }
        .let { ready -> ready.find { it.id == library.settings.value.summaryModel } ?: ready.firstOrNull() }

/**
 * Transcribes and summarizes one recording at a time. Everything stops while a recording is running and carries on
 * afterwards. Nothing here ever changes or deletes the audio.
 */
class Processor(
    private val library: Library,
    private val engines: Engines,
    private val contextTokens: Int,
    private val recording: StateFlow<Boolean>,
    scope: CoroutineScope,
) {
    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()

    /** Only one model may be in memory at a time. */
    private val modelLock = Mutex()

    init {
        scope.launch(Dispatchers.Default) {
            while (true) work(_jobs.first { it.isNotEmpty() }.first())
        }
    }

    fun enqueue(recordingId: String, vararg steps: Step) {
        save { library.update(recordingId) { it.copy(error = null) } }
        _jobs.update { jobs -> if (jobs.any { it.recordingId == recordingId }) jobs else jobs + Job(recordingId, steps.toList()) }
    }

    /** Stops the work for good. It is not picked up again by itself. */
    fun cancel(recordingId: String) {
        remove(recordingId)
        save { library.update(recordingId) { it.copy(attempts = MAX_ATTEMPTS) } }
    }

    private fun remove(recordingId: String) = _jobs.update { jobs -> jobs.filterNot { it.recordingId == recordingId } }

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
            modelLock.withLock { runUnlessInterrupted(job.recordingId) { process(job) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) { // includes OutOfMemoryError and missing native libraries
            save { library.update(job.recordingId) { it.copy(error = e.message ?: e.toString()) } }
            true
        }
        if (finished) {
            remove(job.recordingId)
        } else {
            save { library.update(job.recordingId) { it.copy(attempts = 0) } } // interrupted by a recording, which is nobody's fault
            setProgress(job.recordingId, null)
        }
    }

    /** Returns false if it had to stop because a recording started. */
    private suspend fun runUnlessInterrupted(id: String, block: suspend () -> Unit): Boolean = coroutineScope {
        val work = async(Dispatchers.Default) { block() }
        val recordingWatch = launch { recording.first { it }; work.cancel() }
        val cancelWatch = launch { _jobs.first { jobs -> jobs.none { it.recordingId == id } }; work.cancel() }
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
                setProgress(id, (index + done) / total)
            }
            progress(0f)
            when (step) {
                Step.Transcribe -> transcribe(id, progress)
                Step.Summarize -> {
                    val transcript = library.transcript(id) ?: error("There is no transcript to summarize yet")
                    val recording = library.get(id) ?: return
                    if (transcript.segments.isEmpty()) error("No speech was found in this recording")
                    engines.openLanguageModel().use { model ->
                        library.saveSummary(id, Summarizer(model, contextTokens).summarize(recording, transcript, progress))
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

    private fun setProgress(id: String, progress: Float?) =
        _jobs.update { jobs -> jobs.map { if (it.recordingId == id) it.copy(progress = progress) else it } }

    /** Answers a question from the transcripts, using the on-device model. */
    suspend fun answer(question: String, onlyRecording: String? = null, onText: (String) -> Unit = {}): Answer {
        val sources = PassageSearch.over(library, onlyRecording).find(question)
        if (sources.isEmpty()) return Answer("Nothing in your transcripts matches that question.", emptyList())
        check(!recording.value) { "Questions are paused while recording" }
        return modelLock.withLock {
            engines.openLanguageModel().use { model ->
                Answer(plainFormulas(model.generate(buildQuestionPrompt(question, sources), maxTokens = 600) { onText(plainFormulas(it)) }), sources)
            }
        }
    }

    companion object {
        const val MAX_ATTEMPTS = 3
    }
}
