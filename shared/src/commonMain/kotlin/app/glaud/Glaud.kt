package app.glaud

import app.glaud.ai.LocalEngines
import app.glaud.ai.ModelCatalog
import app.glaud.ai.ModelStore
import app.glaud.ai.Processor
import app.glaud.ai.Stage
import app.glaud.ai.Step
import app.glaud.ai.buildSummaryPrompt
import app.glaud.ai.local.Device
import app.glaud.ai.transcriptLines
import app.glaud.audio.OggOpusReader
import app.glaud.audio.PcmSink
import app.glaud.audio.Player
import app.glaud.audio.Recorder
import app.glaud.store.Library
import app.glaud.store.Recording
import app.glaud.sync.Pairing
import app.glaud.sync.Sender
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge

/** The whole app minus its screens and platform glue. One instance per process. */
class Glaud(root: File, val device: Device, val scope: CoroutineScope, openSpeaker: () -> PcmSink) {
    val library = Library(root)
    val models = ModelStore(File(root, "models"), listOf(ModelCatalog.speech, device.localModel.files))
    val recorder = Recorder(library, scope) {
        onRecorded(it)
        processNew(it)
    }
    val processor = Processor(library, LocalEngines(library, models, device), recorder.isRecording, scope)
    val player = Player(openSpeaker)

    /** Called when a recording has just been saved, before anything is done with it. */
    var onRecorded: (Recording) -> Unit = {}

    /** Called whenever a recording should go to the paired computer. Set by the app. */
    var onSendToComputer: () -> Unit = {}

    /** Starts whatever should happen by itself after a recording is saved or imported. */
    fun processNew(recording: Recording) {
        val settings = library.settings.value
        when {
            settings.computer != null -> sendToComputer(recording.id)
            settings.transcribeAutomatically && models.isReady(ModelCatalog.speech.id) -> processHere(recording.id)
        }
    }

    /**
     * Picks up everything that should have a transcript by now but does not: work cut short when the app was closed or
     * killed, recordings made before the speech model was downloaded, and ones still waiting for a computer that is away.
     */
    fun resumeWork() {
        val settings = library.settings.value
        if (!settings.transcribeAutomatically || !models.isReady(ModelCatalog.speech.id)) return
        val overdue = System.currentTimeMillis() - WAIT_FOR_COMPUTER_MS
        for (item in library.items.value) {
            val recording = item.recording
            val endedAt = recording.createdAtMs + (recording.durationMs ?: continue)
            val unfinished = !item.hasTranscript || library.checkpointFile(recording.id).exists()
            if (!unfinished || recording.error != null || recording.attempts >= Processor.MAX_ATTEMPTS) continue
            when {
                !recording.sendToComputer -> processHere(recording.id)
                // The computer still gets its turn, for the summary and a second opinion on the text.
                endedAt < overdue -> processor.enqueue(recording.id, Step.Transcribe)
            }
        }
    }

    /** Adds existing audio. [convert] writes the given file as Ogg Opus, and may take a while. */
    fun import(name: String, convert: (File) -> Unit) {
        val recording = library.create(library.settings.value.defaultKind, title = name)
        try {
            convert(library.audioFile(recording.id))
            library.update(recording.id) { it.copy(durationMs = OggOpusReader.durationMs(library.audioFile(recording.id))) }
        } catch (e: Throwable) {
            library.discard(recording.id)
            throw e
        }
        library.get(recording.id)?.let(::processNew)
    }

    private val fromComputer = MutableSharedFlow<Recording>(extraBufferCapacity = 64)

    /** Emits each recording whose notes have just been finished, here or on the paired computer. */
    val finished: Flow<Recording> get() = merge(finishedHere, fromComputer)

    private val finishedHere: Flow<Recording> = flow {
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

    /**
     * Exchanges recordings and notes with the paired computer, and writes the transcript here if that takes too long or
     * fails. Returns false if something is still waiting, so call it again later.
     */
    suspend fun sync(findOnNetwork: suspend (Pairing) -> String?): Boolean {
        val done = Sender(library, findOnNetwork, onNotes = fromComputer::tryEmit, onRefused = { if (models.isReady(ModelCatalog.speech.id)) processHere(it.id) }).run()
        if (!done) resumeWork()
        return done
    }

    /** Transcribes on this device, and summarizes too if that is switched on and possible. */
    fun processHere(id: String) {
        library.update(id) { it.copy(sendToComputer = false, attempts = if (it.attempts >= Processor.MAX_ATTEMPTS) 0 else it.attempts) }
        val summarize = library.settings.value.summarizeAutomatically && canSummarize()
        if (summarize) processor.enqueue(id, Step.Transcribe, Step.Summarize) else processor.enqueue(id, Step.Transcribe)
    }

    /** What to ask a chat app that gets the audio itself, for when there is no transcript. */
    fun audioPrompt(id: String): String? = library.get(id)?.let { buildSummaryPrompt(it, "", Stage.Audio) }

    fun canSummarize() = library.settings.value.ownServer != null || models.isReady(device.localModel.files.id)

    /** The full prompt and transcript, ready to paste into any chat app. */
    fun exportPrompt(id: String): String? {
        val recording = library.get(id) ?: return null
        val transcript = library.transcript(id) ?: return null
        return buildSummaryPrompt(recording, transcriptLines(transcript, recording.marks, recording.gaps).joinToString("\n"))
    }

    companion object {
        /** After this long without the computer, this device writes the transcript itself. */
        const val WAIT_FOR_COMPUTER_MS = 30 * 60_000L
    }
}
