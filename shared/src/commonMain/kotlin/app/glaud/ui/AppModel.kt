package app.glaud.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.glaud.Glaud
import app.glaud.data.Pairing
import app.glaud.data.Recording
import app.glaud.data.Transcript
import app.glaud.picture.NewPicture
import app.glaud.picture.PicturesForChat
import app.glaud.picture.nameOf
import app.glaud.prompt.PassageSearch
import app.glaud.prompt.buildQuestionPrompt
import app.glaud.prompt.pictureLabel
import app.glaud.prompt.transcriptLines
import app.glaud.store.ChatApp
import app.glaud.work.Answer
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class Tab(val label: String) { Recordings("Recordings"), Ask("Ask"), Settings("Settings") }

/** Screen state. Everything that must survive a restart lives in the library instead. */
class AppModel(val glaud: Glaud, val platform: Platform) {
    var tab by mutableStateOf(Tab.Recordings)
    var openRecording by mutableStateOf<String?>(null)

    /** The name of the folder whose recordings are listed. Null for the list of all folders. */
    var openFolder by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)

    var question by mutableStateOf("")
    var answer by mutableStateOf<Answer?>(null)
        private set
    var partialAnswer by mutableStateOf<String?>(null)
        private set

    /** How far converting audio for a chat app is. Null while there is nothing to convert. */
    var preparing by mutableStateOf<Float?>(null)

    fun open(id: String) {
        tab = Tab.Recordings
        openRecording = id
        openFolder = glaud.library.get(id)?.folder?.name
    }

    /** Runs a change that a button asked for. On a full storage it can fail, which must not close the app. */
    fun change(block: () -> Unit) = try {
        block()
    } catch (e: IOException) {
        message = "Could not save that: ${e.message}"
    }

    /** Offered for the rest of the day, so that it does not get in the way on old recordings. */
    fun canContinue(recording: Recording) = !glaud.recorder.isRecording.value && !recording.received &&
        System.currentTimeMillis() - recording.createdAtMs - (recording.durationMs ?: 0) < 12 * 3_600_000L

    val canGoBack: Boolean get() = openRecording != null || openFolder != null || tab != Tab.Recordings

    fun back() {
        when {
            tab != Tab.Recordings -> tab = Tab.Recordings
            openRecording != null -> openRecording = null
            else -> openFolder = null
        }
    }

    /** Moves a recording to the bin. */
    fun delete(id: String) {
        if (isRunning(id)) return
        openRecording = null
        glaud.scope.launch(Dispatchers.IO) { moveToBin(id) }
    }

    /** Windows refuses for a moment if the recording was just being played or transcribed. */
    private suspend fun moveToBin(id: String) {
        glaud.player.stop()
        glaud.processor.cancel(id)
        for (attempt in 1..10) {
            try {
                return glaud.library.delete(id)
            } catch (e: IOException) {
                if (attempt == 10) message = "Could not delete it: ${e.message}"
            }
            delay(300)
        }
    }

    /** Makes one recording out of two, see [Glaud.combine]. The two only go to the bin once it is complete. */
    fun combine(main: Recording, other: Recording, otherFirst: Boolean, missed: String) {
        glaud.scope.launch(Dispatchers.IO) {
            val new = try {
                glaud.combine(main, other, otherFirst, missed)
            } catch (e: Exception) {
                message = "Could not combine them, so both are as they were: ${e.message}"
                return@launch
            }
            open(new.id)
            for (part in listOf(main, other)) moveToBin(part.id)
        }
    }

    /** True for the recording that is being made right now. */
    fun isRunning(id: String) = glaud.recorder.live.value?.id == id

    fun ask() {
        val text = question.trim()
        if (text.isEmpty() || partialAnswer != null) return
        answer = null
        partialAnswer = ""
        glaud.scope.launch {
            try {
                answer = glaud.processor.answer(text) { partialAnswer = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                message = e.message ?: "That did not work"
            } finally {
                partialAnswer = null
            }
        }
    }

    fun askInChat() {
        val text = question.trim().ifEmpty { return }
        glaud.scope.launch {
            val passages = PassageSearch.over(glaud.library).find(text, limit = 20)
            if (passages.isEmpty()) message = "Nothing in your transcripts matches that question."
            else openChat(buildQuestionPrompt(text, passages))
        }
    }

    /** A note that someone is still writing. It belongs to the moment when they began, because that is what it is about. */
    class Draft(val id: String, val atMs: Long, val text: String)

    var draft by mutableStateOf<Draft?>(null)
        private set

    fun write(id: String, atMs: Long, text: String) {
        if (draft != null && draft?.id != id) saveNote() // of another recording
        draft = if (text.isEmpty()) null else Draft(id, draft?.takeIf { it.id == id }?.atMs ?: atMs, text)
    }

    /** Stays in its field if it cannot be saved. */
    fun saveNote() = change {
        draft?.let { glaud.writeNote(it.id, it.atMs, it.text) }
        draft = null
    }

    init {
        // Whoever presses Stop does not think of what is still in that field.
        glaud.scope.launch { glaud.recorder.live.map { it?.id }.distinctUntilChanged().collect { id -> if (draft != null && draft?.id != id) saveNote() } }
    }

    /** The files that this makes are called like the recording. So this asks for its name first, if it has none yet. */
    fun onceNamed(id: String, action: () -> Unit) {
        if (glaud.library.get(id)?.isUnnamed == true) naming = Naming(id, action) else action()
    }

    /** A recording that needs a name, and what to do afterwards. */
    class Naming(val id: String, val action: () -> Unit)

    var naming by mutableStateOf<Naming?>(null)

    fun sendAudioToChat(id: String) = onceNamed(id) {
        val recording = glaud.library.get(id)
        if (recording != null && preparing == null) {
            val app = glaud.library.settings.value.chatApp
            val pictures = if (!platform.takesPicturesWithAudio(app)) null
            else PicturesForChat(glaud.library, recording, maxFiles = 5) // next to the instructions and up to four parts of audio
            if (pictures == null && recording.pictures.isNotEmpty()) message = "${app.label} takes either sound or pictures, so the pictures stay here. Once there is a transcript, it gets them along with that."
            platform.openChatWithAudio(recording.fileName, glaud.library.audioFile(id), glaud.audioPrompt(id, pictures?.about)!!, pictures, app)
        }
    }

    fun sendFileToChat(id: String) = onceNamed(id) { shareForChat(id, app = null) }

    fun sendToChat(id: String) {
        val app = glaud.library.settings.value.chatApp
        val text = glaud.exportPrompt(id) ?: return
        if (glaud.library.get(id)?.pictures.isNullOrEmpty() && platform.takesAsText(text, app)) openChat(text)
        else onceNamed(id) { shareForChat(id, app) }
    }

    private fun shareForChat(id: String, app: ChatApp?) {
        val recording = glaud.library.get(id) ?: return
        val pictures = PicturesForChat(glaud.library, recording, maxFiles = 9) // ten at once is the most that some apps take
        platform.shareForChat(recording.fileName, pictures, app) { about -> glaud.exportPrompt(id, about).orEmpty() }
    }

    /** The summary and the transcript as Markdown. The pictures become files next to it. */
    fun exportNotes(id: String) = onceNamed(id) {
        val recording = glaud.library.get(id)
        val transcript = glaud.library.transcript(id)
        if (recording != null && transcript != null) {
            val names = recording.pictures.map(recording::nameOf)
            fun linked(text: String, link: (label: String, name: String) -> String) = names.foldIndexed(text) { index, all, name ->
                val label = pictureLabel(index + 1)
                all.replace("($label)", link(label, name))
            }
            val summary = glaud.library.summary(id)?.let { linked(it) { label, name -> "([$label](<$name>))" } + "\n\n---\n\n" }.orEmpty()
            val text = linked(transcriptLines(transcript, recording).joinToString("\n\n")) { label, name -> "![$label](<$name>)" }
            val files = names.zip(recording.pictures) { name, picture -> name to glaud.library.pictureFile(id, picture.file) }.toMap().filterValues(File::exists)
            platform.saveOrShareFile(recording.fileName, "# ${recording.title}\n\n$summary## Transcript\n\n$text\n", files)
        }
    }

    /** Puts pictures where they belong, and says where that is. */
    fun addPictures(pictures: List<() -> NewPicture>) {
        if (pictures.isEmpty()) return
        val shown = openRecording.takeIf { tab == Tab.Recordings }
        glaud.scope.launch(Dispatchers.IO) {
            val result = glaud.pictures.add(pictures, shown)
            message = result.message
            val id = result.recordingId ?: return@launch
            glaud.tellComputer(id)
            if (!isRunning(id)) open(id)
        }
    }

    private fun openChat(text: String) {
        message = platform.openChat(text, glaud.library.settings.value.chatApp)
    }

    fun pair(link: String) {
        val pairing = Pairing.parse(link)
        if (pairing == null) {
            message = "That is not a Glaud pairing code"
        } else {
            glaud.library.updateSettings { it.copy(computer = pairing) }
            glaud.contactComputer()
            message = "Paired with ${pairing.name}. New recordings will be processed there."
        }
    }
}
