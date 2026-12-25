package app.glaud

import app.glaud.audio.OggOpusReader
import app.glaud.audio.PcmSink
import app.glaud.audio.Player
import app.glaud.audio.Recorder
import app.glaud.picture.PicturePlacer
import app.glaud.prompt.buildAudioPrompt
import app.glaud.prompt.buildSummaryPrompt
import app.glaud.prompt.transcriptLines
import app.glaud.speech.Transcriber
import app.glaud.speech.quietly
import app.glaud.speech.sherpaModels
import app.glaud.speech.speechModelFiles
import app.glaud.store.Library
import app.glaud.store.ModelDownload
import app.glaud.store.Recording
import app.glaud.sync.Pairing
import app.glaud.sync.Sender
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.merge

/** The whole app minus its screens and platform glue. One instance per process. */
class Glaud(root: File, device: Device, val scope: CoroutineScope, openSpeaker: () -> PcmSink) {
    val library = Library(root)
    val speechModel = ModelDownload(File(root, "models"), speechModelFiles, scope)
    val recorder = Recorder(library, scope) {
        onRecorded(it)
        processNew(it)
    }

    /** Null if the app was built without them. Looked up late, so that they cannot get in the way of a recording. */
    val localModels: LocalModels? by lazy { LocalModels.find(root, device, scope) }

    val processor = Processor(library, recorder.isRecording, scope, { audio, labelSpeakers, checkpoint, fast, onProgress ->
        check(speechModel.isReady) { "Download the speech model in Settings first" }
        val write = {
            Transcriber(sherpaModels(speechModel.dir, device.threads(fast)), library.voices.value).transcribe(audio, labelSpeakers, checkpoint, onProgress)
        }
        if (fast) write() else quietly(write)
    }, capacity = device.capacity) { localModels }

    val player = Player(openSpeaker)
    val pictures = PicturePlacer(library, recorder, player)

    /** Called when a recording has just been saved, before anything is done with it. */
    var onRecorded: (Recording) -> Unit = {}

    /** Called whenever a recording should go to the paired computer. Set by the app. */
    var onSendToComputer: () -> Unit = {}

    /** Starts whatever should happen by itself after a recording is saved or imported. */
    fun processNew(recording: Recording) {
        val settings = library.settings.value
        when {
            settings.computer != null -> sendToComputer(recording.id)
            settings.transcribeAutomatically && speechModel.isReady -> processHere(recording.id)
        }
    }

    /** Ends the recording that was running when the app died, for when it is not continued. From here on it is like any other. */
    fun endInterrupted(): Recording? {
        val recording = library.interrupted?.let(library::get) ?: return null
        attempt { library.setActive(null) }
        processNew(recording)
        return recording
    }

    /**
     * Picks up everything that should have a transcript by now but does not: work cut short when the app was closed or
     * killed, recordings made before the speech model was downloaded, and ones still waiting for a computer that is away.
     * Speakers that are still missing are added, and summaries that were cut short start over.
     */
    fun resumeWork() {
        if (!speechModel.isReady) return
        val automatic = library.settings.value.transcribeAutomatically
        val overdue = System.currentTimeMillis() - WAIT_FOR_COMPUTER_MS
        for (item in library.items.value) {
            val recording = item.recording
            val endedAt = recording.createdAtMs + (recording.durationMs ?: continue)
            val givenUp = recording.attempts >= Processor.MAX_ATTEMPTS
            // The computer still gets its turn, for the summary and a second opinion on the text.
            val isTurn = !recording.sendToComputer || endedAt < overdue
            when {
                recording.error != null -> continue
                !item.hasTranscript || library.checkpointFile(recording.id).exists() -> if (automatic && isTurn && !givenUp) processor.enqueue(recording.id, Step.Transcribe)
                library.unlabelledFile(recording.id).exists() -> if (isTurn) processor.enqueue(recording.id, Step.LabelSpeakers)
                recording.attempts > 0 && !givenUp && localModels?.ready?.value == true -> processor.enqueue(recording.id, Step.Summarize)
            }
        }
    }

    /** Adds existing audio. [convert] writes the given file as Ogg Opus, and may take a while. */
    fun import(name: String, convert: (File) -> Unit) {
        val recording = library.create(library.settings.value.defaultKind, title = name)
        try {
            convert(library.audioFile(recording.id))
            library.update(recording.id) { it.copy(durationMs = OggOpusReader.durationMs(library.audioFile(recording.id)), imported = true) }
        } catch (e: Throwable) {
            library.discard(recording.id)
            throw e
        }
        library.get(recording.id)?.let(::processNew)
    }

    private val fromComputer = MutableSharedFlow<Finished>(extraBufferCapacity = 64)

    /** Transcripts and summaries as they get ready, here or on the paired computer. */
    val finished: Flow<Finished> get() = merge(processor.finished, fromComputer)

    fun sendToComputer(id: String) {
        library.update(id) { it.copy(sendToComputer = true, error = null) }
        onSendToComputer()
    }

    /**
     * Exchanges recordings and notes with the paired computer, and writes the transcript here if that takes too long or
     * fails. Returns false if something is still waiting, so call it again later.
     */
    suspend fun sync(findOnNetwork: suspend (Pairing) -> String?): Boolean {
        fun received(finished: Finished) {
            val id = finished.recording.id
            if (processor.jobs.value.any { it.recordingId == id && it.step != Step.Summarize }) processor.cancel(id) // the computer was faster
            fromComputer.tryEmit(finished)
        }
        val done = Sender(library, findOnNetwork, onFinished = ::received, onRefused = { if (speechModel.isReady) processHere(it.id) }).run()
        if (!done) resumeWork()
        return done
    }

    /** Transcribes on this device, at once if someone [asked] for it. A summary follows if that is switched on and possible. */
    fun processHere(id: String, asked: Boolean = false) {
        library.update(id) { it.copy(sendToComputer = false, attempts = if (it.attempts >= Processor.MAX_ATTEMPTS) 0 else it.attempts) }
        processor.enqueue(id, Step.Transcribe, asked)
    }

    /** Gives a recording another name, here and on the paired computer. */
    fun rename(id: String, title: String) {
        if (title.isBlank()) return
        library.update(id) { it.copy(title = title.trim()) }
        tellComputer(id)
    }

    /** Lets the paired computer know that the name or the pictures have changed, if it has this recording. */
    fun tellComputer(id: String) {
        if (library.get(id)?.sentDetails != null) onSendToComputer()
    }

    /** What to ask a chat app that gets the audio itself, for when there is no transcript. */
    fun audioPrompt(id: String, aboutPictures: String? = null): String? = library.get(id)?.let { buildAudioPrompt(it, aboutPictures) }

    /** The full prompt and transcript, ready to paste into any chat app. [aboutPictures] says that it gets the pictures as well. */
    fun exportPrompt(id: String, aboutPictures: String? = null): String? {
        val recording = library.get(id) ?: return null
        val transcript = library.transcript(id) ?: return null
        return buildSummaryPrompt(recording, transcriptLines(transcript, recording).joinToString("\n"), aboutPictures)
    }

    companion object {
        /** After this long without the computer, this device writes the transcript itself. */
        const val WAIT_FOR_COMPUTER_MS = 30 * 60_000L
    }
}
