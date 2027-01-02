package app.glaud

import app.glaud.audio.OggOpusReader
import app.glaud.audio.PcmSink
import app.glaud.audio.Player
import app.glaud.data.Folder
import app.glaud.data.ME
import app.glaud.data.Mark
import app.glaud.data.Pairing
import app.glaud.data.Person
import app.glaud.data.Recording
import app.glaud.data.Talking
import app.glaud.data.attempt
import app.glaud.data.combinationOf
import app.glaud.picture.PicturePlacer
import app.glaud.prompt.buildAudioPrompt
import app.glaud.prompt.buildSummaryPrompt
import app.glaud.prompt.transcriptLines
import app.glaud.recording.Recorder
import app.glaud.speech.Transcriber
import app.glaud.speech.quietly
import app.glaud.speech.sherpaModels
import app.glaud.speech.speechModelFiles
import app.glaud.store.Folders
import app.glaud.store.Library
import app.glaud.store.ModelDownload
import app.glaud.sync.Sender
import app.glaud.work.Device
import app.glaud.work.Finished
import app.glaud.work.LocalModels
import app.glaud.work.Processor
import app.glaud.work.Step
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/** The whole app minus its screens and platform glue. One instance per process. */
class Glaud(root: File, device: Device, val scope: CoroutineScope, openSpeaker: () -> PcmSink) {
    val library = Library(root)
    val speechModel = ModelDownload(File(root, "models"), speechModelFiles, scope)
    val recorder = Recorder(library, scope) {
        attempt { onRecorded(it) } // a notification that fails must not cost the transcript
        processNew(it)
    }

    /** Null if the app was built without them. Looked up late, so that they cannot get in the way of a recording. */
    val localModels: LocalModels? by lazy { LocalModels.find(root, device, scope) }

    val processor = Processor(library, recorder.isRecording, scope, { audio, labelSpeakers, checkpoint, terms, breaks, onText, onProgress ->
        check(speechModel.isReady) { "Download the speech model in Settings first" }
        quietly {
            Transcriber(sherpaModels(speechModel.dir, SPEECH_THREADS), library.voices.all.value, breaks).transcribe(audio, labelSpeakers, checkpoint, terms, onText, onProgress)
        }
    }, isPhone = device.isPhone) { localModels }

    val player = Player(openSpeaker)
    val pictures = PicturePlacer(library, recorder, player)

    /** Called when a recording has just been saved, before anything is done with it. */
    var onRecorded: (Recording) -> Unit = {}

    /** Called whenever there is something to tell the paired computer, or to ask it. Set by the app. */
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
        if (recording.durationMs != null) processNew(recording) // otherwise there is no sound in it yet
        return recording
    }

    /**
     * Picks up everything that should have a transcript by now but does not: work cut short when the app was closed or
     * killed, recordings made before the speech model was downloaded, and ones still waiting for a computer that is away.
     * Summaries that were cut short start over.
     */
    fun resumeWork() {
        if (!speechModel.isReady) return
        val automatic = library.settings.value.transcribeAutomatically
        val overdue = System.currentTimeMillis() - WAIT_FOR_COMPUTER_MS
        for (item in library.items.value) {
            val recording = item.recording
            val endedAt = recording.createdAtMs + (recording.durationMs ?: continue)
            if (recording.error != null || recording.attempts >= Processor.MAX_ATTEMPTS) continue
            if (!item.hasTranscript || library.checkpointFile(recording.id).exists()) {
                // The computer still gets its turn, for the summary and a second opinion on the text.
                if (automatic && (!recording.sendToComputer || endedAt < overdue)) processor.enqueue(recording.id, Step.Transcribe)
            } else if (recording.attempts > 0 && localModels?.ready?.value == true) {
                processor.enqueue(recording.id, Step.Summarize)
            }
        }
    }

    /**
     * Adds existing audio. [convert] writes the given file as Ogg Opus, and may take a while. A recording of another device
     * with Glaud says in its [name] when it was made.
     */
    fun import(name: String, folder: Folder? = null, convert: (File) -> Unit) {
        val kind = library.settings.value.defaultKind
        val madeAt = library.madeAt(name)
        val recording = if (madeAt != null) library.create(kind, madeAt, folder) else library.create(kind, folder = folder, title = name)
        try {
            convert(library.audioFile(recording.id))
            library.update(recording.id) { it.copy(durationMs = OggOpusReader.durationMs(library.audioFile(recording.id)), imported = madeAt == null) }
        } catch (e: Throwable) {
            library.discard(recording.id)
            throw e
        }
        library.get(recording.id)?.let(::processNew)
    }

    /** Makes one recording out of two, see [combinationOf], and then one transcript. The two can go to the bin afterwards. */
    fun combine(main: Recording, other: Recording, otherFirst: Boolean = false, missed: String = ""): Recording {
        fun Recording.asSaved() = copy(durationMs = OggOpusReader.durationMs(library.audioFile(id))) // if its end got lost, the other one may have it
        return library.create(combinationOf(main.asSaved(), other.asSaved(), otherFirst, missed)).also(::processNew)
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
            if (processor.jobs.value.any { it.recordingId == id && it.step == Step.Transcribe }) processor.cancel(id) // the computer was faster
            fromComputer.tryEmit(finished)
        }
        val done = Sender(library, findOnNetwork, onFinished = ::received, onRefused = { if (speechModel.isReady) processHere(it.id) }).run()
        if (!done) resumeWork()
        return done
    }

    /** Transcribes on this device. A summary follows if that is switched on and possible. */
    fun processHere(id: String) {
        library.update(id) { it.copy(sendToComputer = false, attempts = if (it.attempts >= Processor.MAX_ATTEMPTS) 0 else it.attempts) }
        processor.enqueue(id, Step.Transcribe)
    }

    /** Writes the transcript again, wherever that is usually done, because it was not checked for the current terms. The old one stays until then. */
    fun transcribeAgain(id: String) = if (library.settings.value.computer != null) sendToComputer(id) else processHere(id)

    /** Gives a recording another name, and maybe another folder, here and on the paired computer. */
    fun rename(id: String, title: String, folder: Folder? = library.get(id)?.folder) {
        if (title.isBlank()) return
        library.update(id) { it.copy(title = title.trim(), folder = folder) }
        tellComputer(id)
    }

    /** Puts a recording into a folder, or takes it out of all of them. */
    fun move(id: String, folder: Folder?) {
        library.update(id) { it.into(folder) }
        tellComputer(id)
    }

    /** Says who a speaker of one recording is, or with null that it is nobody known. They belong to its folder from then on. */
    fun nameSpeaker(id: String, speakerId: Int, person: Person?) {
        library.nameSpeaker(id, speakerId, person?.name.orEmpty())
        if (person != null) addPerson(id, person)
        contactComputer()
    }

    /** Glaud does not recognize this person any more, on any device. */
    fun forgetVoice(name: String) {
        library.voices.forget(name)
        contactComputer()
    }

    /** Someone tapped a name while that [person] was talking. That is enough to learn the voice, once there is a transcript. */
    fun noteTalking(id: String, atMs: Long, person: Person) {
        library.update(id) { it.copy(talking = it.talking + Talking(atMs, person.name)) }
        addPerson(id, person)
    }

    private fun addPerson(id: String, person: Person) {
        val folder = library.get(id)?.folder ?: return
        if (person.name != ME && folder.people.none { it.name == person.name }) savePerson(folder, person)
    }

    /** Adds someone to a folder, or changes the one called [instead]. Another name counts everywhere. */
    fun savePerson(folder: Folder, person: Person, instead: String? = null) {
        saveFolder(folder.with(person, instead))
        if (instead == null || instead == person.name) return
        scope.launch(Dispatchers.IO) {
            attempt { library.renamePerson(instead, person.name) }
            contactComputer()
        }
    }

    /** See [Folders.save]. */
    fun saveFolder(folder: Folder, instead: String = folder.name) {
        library.folders.save(folder, instead)
        contactComputer()
    }

    /** See [Folders.delete]. */
    fun deleteFolder(name: String) {
        library.folders.delete(name)
        contactComputer()
    }

    /** Asks the paired computer for news, and tells it about folders and voices. Without one, nothing happens. */
    fun contactComputer() {
        if (library.settings.value.computer != null) onSendToComputer()
    }

    /** See [Library.writeNote]. The paired computer gets it too. */
    fun writeNote(id: String, atMs: Long, text: String, instead: Mark? = null) {
        library.writeNote(id, atMs, text, instead)
        tellComputer(id)
    }

    /** Lets the paired computer know that something about a recording has changed, if it has this one. */
    fun tellComputer(id: String) {
        if (library.get(id)?.sentDetails != null) onSendToComputer()
    }

    /** What to ask a chat app that gets the audio itself, for when there is no transcript. */
    fun audioPrompt(id: String, aboutPictures: String? = null): String? = library.get(id)?.let { buildAudioPrompt(it, aboutPictures) }

    /** The full prompt and transcript, ready to paste into any chat app. [aboutPictures] says that it gets the pictures as well. */
    fun exportPrompt(id: String, aboutPictures: String? = null): String? {
        val recording = library.get(id) ?: return null
        val transcript = library.transcript(id) ?: return null
        return buildSummaryPrompt(recording, transcriptLines(transcript, recording).joinToString("\n"), aboutPictures, forChat = true)
    }

    companion object {
        /** Few enough that nobody notices while they use the device for something else, and that it stays cool. */
        const val SPEECH_THREADS = 2

        /** After this long without the computer, this device writes the transcript itself. */
        const val WAIT_FOR_COMPUTER_MS = 30 * 60_000L
    }
}
