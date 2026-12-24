package app.glaud

import app.glaud.ai.LocalEngines
import app.glaud.ai.ModelCatalog
import app.glaud.ai.ModelStore
import app.glaud.ai.Processor
import app.glaud.ai.Step
import app.glaud.ai.Workload
import app.glaud.ai.buildSummaryPrompt
import app.glaud.ai.readyLanguageModel
import app.glaud.ai.transcriptLines
import app.glaud.audio.OggOpusReader
import app.glaud.audio.PcmSink
import app.glaud.audio.Player
import app.glaud.audio.Recorder
import app.glaud.store.Library
import app.glaud.store.Recording
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** The whole app minus its screens and platform glue. One instance per process. */
class Glaud(root: File, workload: Workload, val scope: CoroutineScope, openSpeaker: () -> PcmSink) {
    val library = Library(root)
    val models = ModelStore(File(root, "models"))
    val recorder = Recorder(library, scope, ::processNew)
    val processor = Processor(library, LocalEngines(library, models, workload), workload.contextTokens, recorder.isRecording, scope)
    val player = Player(openSpeaker)

    /** Called whenever a recording should go to the paired computer. Set by the phone app. */
    var onSendToComputer: () -> Unit = {}

    /** Starts whatever should happen by itself after a recording is saved or imported. */
    fun processNew(recording: Recording) {
        val settings = library.settings.value
        when {
            settings.computer != null -> sendToComputer(recording.id)
            settings.transcribeAutomatically && models.isReady(ModelCatalog.speech.id) -> processHere(recording.id)
        }
    }

    /** Adds existing audio. [convert] writes the given file as Ogg Opus, and may take a while. */
    fun import(name: String, convert: (File) -> Unit) {
        val recording = library.create(library.settings.value.defaultKind, title = name)
        try {
            convert(library.audioFile(recording.id))
            library.update(recording.id) { it.copy(durationMs = OggOpusReader.durationMs(library.audioFile(recording.id))) }
        } catch (e: Throwable) {
            library.delete(recording.id)
            throw e
        }
        library.get(recording.id)?.let(::processNew)
    }

    /** Emits each recording whose transcript or summary has just been finished on this device. */
    val finished: Flow<Recording> = flow {
        var before = emptySet<String>()
        processor.jobs.collect { jobs ->
            val now = jobs.map { it.recordingId }.toSet()
            for (id in before - now) {
                library.items.value.find { it.recording.id == id }?.takeIf { it.hasTranscript && it.recording.error == null }?.let { emit(it.recording) }
            }
            before = now
        }
    }

    fun sendToComputer(id: String) {
        library.update(id) { it.copy(sendToComputer = true, error = null) }
        onSendToComputer()
    }

    /** Transcribes on this device, and summarizes too if that is switched on and possible. */
    fun processHere(id: String) {
        library.update(id) { it.copy(sendToComputer = false) }
        val summarize = library.settings.value.summarizeAutomatically && canSummarize()
        if (summarize) processor.enqueue(id, Step.Transcribe, Step.Summarize) else processor.enqueue(id, Step.Transcribe)
    }

    fun canSummarize() = readyLanguageModel(library, models) != null

    /** The full prompt and transcript, ready to paste into any chat app. */
    fun exportPrompt(id: String): String? {
        val recording = library.get(id) ?: return null
        val transcript = library.transcript(id) ?: return null
        return buildSummaryPrompt(recording, transcriptLines(transcript, recording.marks).joinToString("\n"))
    }
}
