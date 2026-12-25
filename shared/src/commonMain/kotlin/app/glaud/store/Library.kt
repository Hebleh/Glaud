package app.glaud.store

import app.glaud.Transcript
import app.glaud.attempt
import app.glaud.audio.OggOpusReader
import app.glaud.speech.KnownVoice
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

enum class RecordingKind(val label: String) { Class("Class"), Meeting("Meeting"), Note("Voice note") }

/** A moment the user flagged as important while recording. */
@Serializable
data class Mark(val atMs: Long, val note: String = "")

/** A stretch that was not recorded: the app was killed, something else had the microphone, or the recording was stopped and then continued. */
@Serializable
data class Gap(val atMs: Long, val lostMs: Long)

@Serializable
data class Recording(
    val id: String,
    val title: String,
    val kind: RecordingKind,
    val createdAtMs: Long,
    /** Null while recording, or if the app was killed before the recording was closed. */
    val durationMs: Long? = null,
    val marks: List<Mark> = emptyList(),
    /** Set when this recording should be processed by the paired computer. */
    val sendToComputer: Boolean = false,
    /** Made on another device, which has the original and may still add to it. */
    val received: Boolean = false,
    val error: String? = null,
    val gaps: List<Gap> = emptyList(),
    /** How often its transcript or summary was started without getting any further. Keeps a crash from repeating forever. */
    val attempts: Int = 0,
    /** Why there is no summary from this device. The recording and its transcript are fine. */
    val summaryError: String? = null,
    val deletedAtMs: Long? = null,
    /** What the clock said at the start, and again after every pause and gap. */
    val clock: List<ClockPoint> = emptyList(),
    /** Made by another app, so [createdAtMs] only says when it came here. */
    val imported: Boolean = false,
    /** In the order of the recording. */
    val pictures: List<Picture> = emptyList(),
    /** The [details] that the paired computer has, or null if it does not have this recording. */
    val sentDetails: Int? = null,
) {
    /** The [gaps] that are long enough to mention. */
    val missing: List<Gap> get() = gaps.filter { it.lostMs >= 1_000 }

    /** Stands for everything that people can still change once a recording has ended. */
    val details: Int get() = listOf(title, pictures).hashCode()

    /** True for as long as it has the name that Glaud gave it. */
    val isUnnamed: Boolean get() = title.endsWith(Library.defaultTitle(kind, Instant.ofEpochMilli(createdAtMs)))

    /** What to call a file that is made from it. Classes tend to have the same name every week. */
    val fileName: String
        get() {
            val short = title.take(60).dropLastWhile(Char::isHighSurrogate).trimEnd() // Windows refuses paths that are too long
            return if (isUnnamed) short else "$short, ${FILE_DATE.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(createdAtMs))}"
        }
}

private val FILE_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** A recording plus what has been produced from it so far. */
data class LibraryItem(val recording: Recording, val hasTranscript: Boolean, val hasSummary: Boolean)

/**
 * Everything the app knows, stored as plain files so it stays readable without the app:
 * `recordings/<id>/{recording.json, audio.opus, transcript.json, summary.md, pictures/}`.
 *
 * The audio is the one thing that cannot be made again. It is never deleted by anything but the user, and then only
 * after [KEEP_DELETED_DAYS] days in `trash/`. A recording whose details are damaged is rebuilt from its audio.
 */
class Library(val root: File) {
    private val recordingsDir = File(root, "recordings").apply { mkdirs() }
    private val trashDir = File(root, "trash")
    /** Exists while a recording is running. */
    val activeFile = File(root, "active")
    private val reserveFile = File(root, "reserve.bin")
    private val storedSettings = StoredValue(File(root, "settings.json"), Settings.serializer(), Settings())
    private val storedVoices = StoredValue(File(root, "voices.json"), ListSerializer(KnownVoice.serializer()), emptyList())

    private val _items = MutableStateFlow<List<LibraryItem>>(emptyList())
    val items: StateFlow<List<LibraryItem>> = _items.asStateFlow()

    val settings: StateFlow<Settings> get() = storedSettings.value
    val voices: StateFlow<List<KnownVoice>> get() = storedVoices.value

    private val _trash = MutableStateFlow<List<Recording>>(emptyList())

    /** Recently deleted, newest first. */
    val trash: StateFlow<List<Recording>> = _trash.asStateFlow()

    /** The recording that was running when the app last died, if any, until [setActive] is called. */
    @Volatile var interrupted: String? = null
        private set

    /** Told when a recording is gone for good. */
    var onDeletedForever: (id: String) -> Unit = {}

    init {
        recoverInterrupted()
        refresh()
        interrupted = runCatching { activeFile.readText().trim() }.getOrNull()?.takeIf { (get(it)?.durationMs ?: 0) > 0 }
    }

    /**
     * The interrupted recording, if it makes sense to carry on without asking: it is only minutes old, and it is not
     * failing over and over within seconds.
     */
    fun worthContinuing(): String? {
        val id = interrupted ?: return null
        val age = System.currentTimeMillis() - audioFile(id).lastModified()
        val restarts = get(id)?.gaps.orEmpty().map { it.atMs }
        val hopeless = restarts.size >= 4 && restarts.last() - restarts[restarts.size - 4] < 20_000
        return id.takeIf { age < CONTINUE_WITHIN_MS && !hopeless }
    }

    /** Remembers which recording is running, so that it can be continued if the app dies. */
    fun setActive(id: String?) {
        interrupted = null
        if (id == null) activeFile.deletePatiently() else activeFile.writeAtomically(id)
    }

    /** Sets aside enough room for about two more hours of audio, for when the storage fills up during a class. */
    fun reserveSpace() {
        if (reserveFile.length() >= RESERVE_BYTES || root.usableSpace < RESERVE_BYTES * 10) return
        try {
            reserveFile.outputStream().use { out -> repeat(RESERVE_BYTES / (1 shl 16)) { out.write(Random.nextBytes(1 shl 16)) } }
        } catch (_: IOException) {
            reserveFile.delete()
        }
    }

    fun freeSpace() {
        reserveFile.delete()
    }

    fun audioFile(id: String) = File(dir(id), "audio.opus")

    /** Exists while a transcript is unfinished, see [app.glaud.speech.Checkpoint]. */
    fun checkpointFile(id: String) = File(dir(id), "transcript.partial")

    /** The same, once the text is complete and only who said what is missing. */
    fun unlabelledFile(id: String) = File(dir(id), "speakers.partial")
    private fun transcriptFile(id: String) = File(dir(id), "transcript.json")
    private fun summaryFile(id: String) = File(dir(id), "summary.md")
    private fun metaFile(id: String) = File(dir(id), "recording.json")
    private fun picturesDir(id: String) = File(dir(id), "pictures")

    fun pictureFile(id: String, name: String): File {
        require(isPictureName(name)) { "Invalid picture name" } // these also arrive over the network
        return File(picturesDir(id), name)
    }

    private fun dir(id: String): File {
        require(ID_PATTERN.matches(id)) { "Invalid recording id" } // ids also arrive over the network
        return File(recordingsDir, id)
    }

    @Synchronized
    fun create(kind: RecordingKind, now: Instant = Instant.now(), title: String = defaultTitle(kind, now)): Recording {
        return Recording(newId(now), title, kind, now.toEpochMilli()).also(::add)
    }

    private fun newId(at: Instant): String =
        "${STAMP.withZone(ZoneId.systemDefault()).format(at)}-${(0 until 4).map { ID_CHARS.random() }.joinToString("")}"

    /** Adds or replaces a recording, for example one received from the phone. */
    @Synchronized
    fun add(recording: Recording) {
        dir(recording.id).mkdirs()
        metaFile(recording.id).writeJson(Recording.serializer(), recording)
        refresh()
    }

    fun get(id: String): Recording? = _items.value.find { it.recording.id == id }?.recording

    @Synchronized
    fun update(id: String, change: (Recording) -> Recording) {
        val current = get(id) ?: return // deleted in the meantime
        add(change(current))
    }

    /** Adds a picture to a recording, unless it has the very same one already. */
    fun addPicture(id: String, content: ByteArray, extension: String, atMs: Long, takenAtMs: Long?): Picture {
        val same = get(id)?.pictures?.find { known -> pictureFile(id, known.file).let { it.length() == content.size.toLong() && it.readBytes().contentEquals(content) } }
        if (same != null) return same
        val picture = Picture("${newId(Instant.ofEpochMilli(takenAtMs ?: System.currentTimeMillis()))}.$extension", atMs, takenAtMs)
        savePicture(id, picture.file, content)
        try {
            updatePictures(id) { it + picture }
        } catch (e: IOException) {
            attempt { pictureFile(id, picture.file).delete() }
            throw e
        }
        return picture
    }

    /** Only the file. The details mention it already, or are about to. */
    fun savePicture(id: String, name: String, content: ByteArray) {
        val target = pictureFile(id, name)
        target.parentFile.mkdir() // fails below if the recording has been deleted
        target.writeAtomically(content)
    }

    fun movePicture(id: String, name: String, atMs: Long) = updatePictures(id) { all -> all.map { if (it.file == name) it.copy(atMs = atMs) else it } }

    fun removePicture(id: String, name: String) {
        updatePictures(id) { all -> all.filterNot { it.file == name } }
        pictureFile(id, name).delete()
    }

    private fun updatePictures(id: String, change: (List<Picture>) -> List<Picture>) =
        update(id) { recording -> recording.copy(pictures = change(recording.pictures).sortedBy { it.atMs }) }

    /** Moves a recording to the trash. Works on a full storage too, because that is when people clean up. */
    @Synchronized
    fun delete(id: String) {
        val recording = get(id) ?: return
        val target = File(trashDir.apply { mkdirs() }, id)
        target.deleteRecursively() // an earlier version, if it was sent here again after being deleted
        Files.move(dir(id).toPath(), target.toPath())
        // Without the date it is never deleted by itself, which is the safe way to fail.
        attempt { File(target, "recording.json").writeJson(Recording.serializer(), recording.copy(deletedAtMs = System.currentTimeMillis(), sendToComputer = false)) }
        refresh()
    }

    @Synchronized
    fun restore(id: String) {
        require(ID_PATTERN.matches(id)) { "Invalid recording id" }
        Files.move(File(trashDir, id).toPath(), dir(id).toPath())
        refresh()
        update(id) { it.copy(deletedAtMs = null) }
    }

    @Synchronized
    fun deleteForever(id: String) {
        require(ID_PATTERN.matches(id)) { "Invalid recording id" }
        File(trashDir, id).deleteRecursively()
        refresh()
        onDeletedForever(id)
    }

    /** For recordings that never held anything. */
    @Synchronized
    fun discard(id: String) {
        dir(id).deleteRecursively()
        refresh()
    }

    fun emptyOldTrash() {
        val limit = System.currentTimeMillis() - KEEP_DELETED_DAYS * 24 * 3_600_000L
        for (recording in trash.value) {
            if ((recording.deletedAtMs ?: continue) < limit) deleteForever(recording.id)
        }
    }

    fun transcript(id: String): Transcript? = transcriptFile(id).readJson(Transcript.serializer())

    @Synchronized
    fun saveTranscript(id: String, transcript: Transcript) {
        if (!dir(id).exists()) return
        transcriptFile(id).writeJson(Transcript.serializer(), transcript)
        refresh()
    }

    fun summary(id: String): String? = summaryFile(id).takeIf { it.exists() }?.readText()

    @Synchronized
    fun saveSummary(id: String, summary: String) {
        if (!dir(id).exists()) return
        summaryFile(id).writeAtomically(summary)
        refresh()
    }

    /** Names a speaker in one recording and remembers the voice, so later recordings use the name automatically. */
    @Synchronized
    fun nameSpeaker(id: String, speakerId: Int, name: String) {
        val transcript = transcript(id) ?: return
        val clean = name.trim().ifEmpty { null }
        val speaker = transcript.speakers.find { it.id == speakerId } ?: return
        saveTranscript(id, transcript.copy(speakers = transcript.speakers.map { if (it.id == speakerId) it.copy(name = clean) else it }))
        if (clean != null && speaker.voiceprint.isNotEmpty()) {
            storedVoices.update { known -> known.filterNot { it.name.equals(clean, ignoreCase = true) } + KnownVoice(clean, speaker.voiceprint) }
        }
    }

    /** Adds voices named on another device, without overwriting ones named here. */
    fun addVoices(voices: List<KnownVoice>) {
        if (voices.isNotEmpty()) storedVoices.update { known -> known + voices.filter { new -> known.none { it.name.equals(new.name, ignoreCase = true) } } }
    }

    fun forgetVoice(name: String) = storedVoices.update { known -> known.filterNot { it.name == name } }

    fun updateSettings(change: (Settings) -> Settings) = storedSettings.update(change)

    /** Recordings with no duration were cut short. Their audio is still good up to the last second. */
    private fun recoverInterrupted() {
        for (folder in recordingsDir.listFiles().orEmpty()) {
            val id = folder.name.takeIf(ID_PATTERN::matches) ?: continue
            val known = metaFile(id).readJson(Recording.serializer())
            if (known?.durationMs != null) continue
            try {
                val audio = audioFile(id)
                val duration = if (audio.exists()) OggOpusReader.durationMs(audio) else 0
                if (duration > 0) metaFile(id).writeJson(Recording.serializer(), (known ?: rebuild(id)).copy(durationMs = duration))
            } catch (_: IOException) {
                // Leaves the files alone. The next start tries again.
            }
        }
    }

    private fun rebuild(id: String): Recording {
        val started = timeIn(id) ?: Instant.now()
        val bare = Recording(id, "Recovered, ${defaultTitle(RecordingKind.Class, started)}", RecordingKind.Class, started.toEpochMilli())
        val pictures = picturesDir(id).list().orEmpty().filter(::isPictureName).map { name ->
            val takenAt = timeIn(name)?.toEpochMilli()
            Picture(name, bare.positionOf(takenAt ?: 0), takenAt)
        }
        return bare.copy(pictures = pictures.sortedBy { it.atMs })
    }

    /** The time that the name of a recording or picture starts with. */
    private fun timeIn(name: String): Instant? =
        runCatching { LocalDateTime.parse(name.take(15), STAMP).atZone(ZoneId.systemDefault()).toInstant() }.getOrNull()

    /** Leaves out folders that someone has copied or renamed. Two recordings with the same id would crash the list, on every start. */
    private fun readAll(folder: File) = folder.listFiles().orEmpty().filter { ID_PATTERN.matches(it.name) }.mapNotNull {
        File(it, "recording.json").readJson(Recording.serializer())?.copy(id = it.name)
    }

    @Synchronized
    private fun refresh() {
        _items.value = readAll(recordingsDir).sortedByDescending { it.createdAtMs }.map {
            LibraryItem(it, transcriptFile(it.id).exists(), summaryFile(it.id).exists())
        }
        _trash.value = readAll(trashDir).sortedByDescending { it.deletedAtMs }
    }

    companion object {
        val JSON = Json { ignoreUnknownKeys = true; prettyPrint = true }
        const val KEEP_DELETED_DAYS = 30
        private const val CONTINUE_WITHIN_MS = 15 * 60_000L
        private const val RESERVE_BYTES = 32 shl 20
        private const val ID_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
        private val ID_PATTERN = Regex("[0-9]{8}-[0-9]{6}-[a-z0-9]{4}")
        private val PICTURE_NAME = Regex("[0-9]{8}-[0-9]{6}-[a-z0-9]{4}\\.(jpg|png)")
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

        fun isPictureName(name: String) = PICTURE_NAME.matches(name)

        fun defaultTitle(kind: RecordingKind, at: Instant): String =
            "${kind.label}, ${DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault()).format(at)}"
    }
}
