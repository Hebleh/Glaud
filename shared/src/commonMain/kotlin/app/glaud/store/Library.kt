package app.glaud.store

import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.data.Combination
import app.glaud.data.Folder
import app.glaud.data.KnownVoice
import app.glaud.data.LibraryItem
import app.glaud.data.Mark
import app.glaud.data.Picture
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Transcript
import app.glaud.data.attempt
import app.glaud.data.defaultTitle
import app.glaud.data.positionOf
import app.glaud.data.recognize
import app.glaud.data.withNamesFrom
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * Everything the app knows, stored as plain files so it stays readable without the app:
 * `recordings/<id>/{recording.json, audio.opus, transcript.json, summary.md, pictures/}`. What a [Folder] is about is in
 * each of its recordings, and in `folders.json`.
 *
 * The audio is the one thing that cannot be made again. It is never deleted by anything but the user, and then only
 * after [KEEP_DELETED_DAYS] days in `trash/`. A recording whose details are damaged is rebuilt from its audio.
 */
class Library(val root: File) {
    private val recordingsDir = File(root, "recordings").apply { mkdirs() }
    private val trashDir = File(root, "trash")
    /** For a recording that is still being put together out of two others. */
    private val draftDir = File(root, "draft").apply { deleteRecursively() }
    /** Exists while a recording is running. */
    val activeFile = File(root, "active")
    private val reserveFile = File(root, "reserve.bin")
    private val storedSettings = StoredValue(File(root, "settings.json"), Settings.serializer(), Settings())

    private val _items = MutableStateFlow<List<LibraryItem>>(emptyList())
    val items: StateFlow<List<LibraryItem>> = _items.asStateFlow()

    val voices = Voices(root)
    val folders = Folders(this)
    val settings: StateFlow<Settings> get() = storedSettings.value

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
        folders.adopt()
        interrupted = runCatching { activeFile.readText().trim() }.getOrNull()?.takeIf { get(it) != null }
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

    /** Exists while a transcript is unfinished, see Checkpoint.kt. */
    fun checkpointFile(id: String) = File(dir(id), "transcript.partial")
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
    fun create(kind: RecordingKind, now: Instant = Instant.now(), folder: Folder? = null, title: String = defaultTitle(kind, now, folder)): Recording {
        return Recording(newId(now), title, kind, now.toEpochMilli(), folder = folder).also(::add)
    }

    /**
     * Makes the new recording of a [combination]. It only appears once it is complete, so if anything fails, or the app dies
     * halfway, it is as if nobody had asked. The two that it is made of stay as they are.
     */
    fun create(combination: Combination): Recording = synchronized(draftDir) { // not this library, because a recording may be running
        try {
            draftDir.mkdirs()
            val audio = File(draftDir, "audio.opus")
            OggOpusWriter(audio).use { all -> for (part in combination.stretches) all.copy(audioFile(part.id), part.fromMs, part.toMs) }
            val length = OggOpusReader.durationMs(audio)
            if (length < combination.recording.durationMs!! - 1_000) throw IOException("Some of the sound is missing")
            audio.setLastModified(combination.stretches.last().endTimeMs) // for whoever continues it, see Recorder
            val pictures = combination.recording.pictures.filter { picture ->
                val file = combination.parts.map { pictureFile(it, picture.file) }.find { it.exists() }
                file?.copyTo(File(draftDir, "pictures/${picture.file}")) != null
            }
            val new = combination.recording.run { copy(id = newId(createdAt), durationMs = length, pictures = pictures) }
            File(draftDir, "recording.json").writeJson(Recording.serializer(), new)
            synchronized(this) {
                Files.move(draftDir.toPath(), dir(new.id).toPath())
                show(new)
            }
            new
        } finally {
            draftDir.deleteRecursively()
        }
    }

    private fun newId(at: Instant): String =
        "${STAMP.withZone(ZoneId.systemDefault()).format(at)}-${(0 until 4).map { ID_CHARS.random() }.joinToString("")}"

    /** Adds or replaces a recording, for example one received from the phone. */
    @Synchronized
    fun add(recording: Recording) {
        dir(recording.id).mkdirs()
        metaFile(recording.id).writeJson(Recording.serializer(), recording)
        show(recording)
    }

    fun get(id: String): Recording? = _items.value.find { it.recording.id == id }?.recording

    @Synchronized
    fun update(id: String, change: (Recording) -> Recording) {
        val current = get(id) ?: return // deleted in the meantime
        add(change(current))
    }

    /** Adds a note [instead] of another one, if there is one. An empty text only removes that. */
    fun writeNote(id: String, atMs: Long, text: String, instead: Mark? = null) = update(id) { recording ->
        val note = Mark(atMs, text.trim()).takeIf { it.note.isNotEmpty() }
        recording.copy(
            marks = (recording.marks.filterNot { it == instead || it == note } + listOfNotNull(note)).sortedBy { it.atMs },
            removedNotes = (recording.removedNotes + listOfNotNull(instead)).filterNot { it == note },
        )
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
        update(id) { recording -> recording.copy(pictures = recording.pictures.filterNot { it.file == name }, removedPictures = recording.removedPictures + name) }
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
        if (interrupted == id) attempt { setActive(null) } // nobody wants to continue it any more
        refresh()
    }

    /** How much sound a recording in the bin has, or 0 if it is not there. */
    fun deletedBytes(id: String): Long = File(deletedDir(id), "audio.opus").length()

    /** The transcript of a recording in the bin, if it has one. */
    fun deletedTranscript(id: String): Transcript? = File(deletedDir(id), "transcript.json").readJson(Transcript.serializer())

    private fun deletedDir(id: String): File {
        require(ID_PATTERN.matches(id)) { "Invalid recording id" }
        return File(trashDir, id)
    }

    fun restore(id: String) {
        synchronized(this) {
            Files.move(deletedDir(id).toPath(), dir(id).toPath())
            refresh()
            update(id) { it.copy(deletedAtMs = null) }
        }
        folders.adopt()
    }

    @Synchronized
    fun deleteForever(id: String) {
        deletedDir(id).deleteRecursively()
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

    /** Everybody who is known by now has a name in it. */
    fun transcript(id: String): Transcript? = writtenTranscript(id)?.recognize(voices.all.value)

    /** Only has the names that the user gave to the speakers of this very recording. */
    fun writtenTranscript(id: String): Transcript? = transcriptFile(id).readJson(Transcript.serializer())

    /**
     * Saves a transcript that is complete now, written here or on the paired computer. It gets the names that the user
     * tapped during the recording, or gave to the speakers when it was written [before].
     */
    @Synchronized
    fun finishTranscript(id: String, transcript: Transcript, before: Transcript? = null): Transcript {
        val recording = get(id) ?: return transcript
        val current = writtenTranscript(id)
        val tapped = transcript.withNamesFrom(recording.talking)
        val named = tapped.withNamesFrom(before).withNamesFrom(current)
        if (named != current) saveTranscript(id, named)
        val names = recording.talking.map { it.name }
        voices.learn((named.speakers intersect tapped.speakers.toSet()).filter { it.name in names }.map { KnownVoice(it.name!!, it.voiceprint, recording.createdAtMs) })
        return named
    }

    @Synchronized
    fun saveTranscript(id: String, transcript: Transcript) {
        if (!dir(id).exists()) return
        transcriptFile(id).writeJson(Transcript.serializer(), transcript)
        get(id)?.let(::show)
    }

    fun summary(id: String): String? = summaryFile(id).takeIf { it.exists() }?.readText()

    @Synchronized
    fun saveSummary(id: String, summary: String) {
        if (!dir(id).exists()) return
        summaryFile(id).writeAtomically(summary)
        get(id)?.let(::show)
    }

    /** Says who a speaker of one recording is. The voice is recognized everywhere from then on. Without a [name] it is nobody known. */
    @Synchronized
    fun nameSpeaker(id: String, speakerId: Int, name: String) {
        val transcript = writtenTranscript(id) ?: return
        val speaker = transcript.speakers.find { it.id == speakerId } ?: return
        saveTranscript(id, transcript.copy(speakers = transcript.speakers.map { if (it.id == speakerId) it.copy(name = name.trim()) else it }))
        if (name.isBlank()) voices.forget(speaker.voiceprint) else voices.learn(listOf(KnownVoice(name, speaker.voiceprint, System.currentTimeMillis())))
    }

    /** Someone is called [new] from now on, wherever they come up. Reads every transcript, so not on the main thread. */
    fun renamePerson(old: String, new: String) {
        voices.rename(old, new)
        for (folder in folders.all.value) folder.people.find { it.name == old }?.let { folders.save(folder.with(it.copy(name = new), instead = old)) }
        for (item in items.value) synchronized(this) {
            val id = item.recording.id
            if (item.recording.talking.any { it.name == old }) update(id) { recording -> recording.copy(talking = recording.talking.map { if (it.name == old) it.copy(name = new) else it }) }
            val transcript = writtenTranscript(id)?.takeIf { written -> written.speakers.any { it.name == old } }
            if (transcript != null) saveTranscript(id, transcript.copy(speakers = transcript.speakers.map { if (it.name == old) it.copy(name = new) else it }))
        }
    }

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

    /** When a recording was made that Glaud gave this file [name], maybe on another device. Null for any other file. */
    fun madeAt(name: String): Instant? = ID_PATTERN.find(name)?.let { timeIn(it.value) }

    /** Leaves out folders that someone has copied or renamed. Two recordings with the same id would crash the list, on every start. */
    private fun readAll(folder: File) = folder.listFiles().orEmpty().filter { ID_PATTERN.matches(it.name) }.mapNotNull {
        File(it, "recording.json").readJson(Recording.serializer())?.copy(id = it.name)
    }

    private fun itemOf(recording: Recording) = LibraryItem(recording, transcriptFile(recording.id).lastModified(), summaryFile(recording.id).lastModified())

    /** One recording that has changed. Reading all of them again would take longer with every one that is made. */
    private fun show(recording: Recording) {
        _items.value = (_items.value.filterNot { it.recording.id == recording.id } + itemOf(recording)).sortedByDescending { it.recording.createdAtMs }
    }

    /** Gives every recording the current version of its folder. */
    @Synchronized
    internal fun showFolders() {
        _items.value = _items.value.map { it.copy(recording = folders.upToDate(it.recording)) }
    }

    @Synchronized
    private fun refresh() {
        _items.value = readAll(recordingsDir).sortedByDescending { it.createdAtMs }.map { itemOf(folders.upToDate(it)) }
        _trash.value = readAll(trashDir).sortedByDescending { it.deletedAtMs }
    }

    companion object {
        /** Also reads what a newer version wrote, as far as it knows it. */
        val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true; prettyPrint = true }
        const val KEEP_DELETED_DAYS = 30
        private const val CONTINUE_WITHIN_MS = 15 * 60_000L
        private const val RESERVE_BYTES = 32 shl 20
        private const val ID_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
        private val ID_PATTERN = Regex("[0-9]{8}-[0-9]{6}-[a-z0-9]{4}")
        private val PICTURE_NAME = Regex("[0-9]{8}-[0-9]{6}-[a-z0-9]{4}\\.(jpg|png)")
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

        fun isPictureName(name: String) = PICTURE_NAME.matches(name)
    }
}
