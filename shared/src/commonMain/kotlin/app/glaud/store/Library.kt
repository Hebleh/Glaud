package app.glaud.store

import app.glaud.Transcript
import app.glaud.audio.OggOpusReader
import app.glaud.speech.KnownVoice
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

enum class RecordingKind(val label: String) { Class("Class"), Meeting("Meeting"), Note("Voice note") }

/** A moment the user flagged as important while recording. */
@Serializable
data class Mark(val atMs: Long, val note: String = "")

/** A stretch that was not recorded, because the app was killed or the recording was stopped and then continued. */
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
    val error: String? = null,
    val gaps: List<Gap> = emptyList(),
    /** How often transcribing was started without getting any further. Keeps a crash from repeating forever. */
    val attempts: Int = 0,
    val deletedAtMs: Long? = null,
)

/** A recording plus what has been produced from it so far. */
data class LibraryItem(val recording: Recording, val hasTranscript: Boolean, val hasSummary: Boolean)

/**
 * Everything the app knows, stored as plain files so it stays readable without the app:
 * `recordings/<id>/{recording.json, audio.opus, transcript.json, summary.md}`.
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
    private val voicesFile = File(root, "voices.json")
    private val settingsFile = File(root, "settings.json")

    private val _items = MutableStateFlow<List<LibraryItem>>(emptyList())
    val items: StateFlow<List<LibraryItem>> = _items.asStateFlow()

    private val _settings = MutableStateFlow(read(settingsFile, Settings.serializer()) ?: Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _voices = MutableStateFlow(read(voicesFile, ListSerializer(KnownVoice.serializer())) ?: emptyList())
    val voices: StateFlow<List<KnownVoice>> = _voices.asStateFlow()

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
        if (id == null) activeFile.delete() else writeAtomically(activeFile, id)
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
    private fun transcriptFile(id: String) = File(dir(id), "transcript.json")
    private fun summaryFile(id: String) = File(dir(id), "summary.md")
    private fun metaFile(id: String) = File(dir(id), "recording.json")

    private fun dir(id: String): File {
        require(ID_PATTERN.matches(id)) { "Invalid recording id" } // ids also arrive over the network
        return File(recordingsDir, id)
    }

    @Synchronized
    fun create(kind: RecordingKind, now: Instant = Instant.now(), title: String = defaultTitle(kind, now)): Recording {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault()).format(now)
        val id = "$stamp-${(0 until 4).map { ID_CHARS.random() }.joinToString("")}"
        return Recording(id, title, kind, now.toEpochMilli()).also(::add)
    }

    /** Adds or replaces a recording, for example one received from the phone. */
    @Synchronized
    fun add(recording: Recording) {
        dir(recording.id).mkdirs()
        write(metaFile(recording.id), Recording.serializer(), recording)
        refresh()
    }

    fun get(id: String): Recording? = _items.value.find { it.recording.id == id }?.recording

    @Synchronized
    fun update(id: String, change: (Recording) -> Recording) {
        val current = get(id) ?: return // deleted in the meantime
        add(change(current))
    }

    /** Moves a recording to the trash. */
    @Synchronized
    fun delete(id: String) {
        val recording = get(id) ?: return
        write(metaFile(id), Recording.serializer(), recording.copy(deletedAtMs = System.currentTimeMillis(), sendToComputer = false))
        trashDir.mkdirs()
        File(trashDir, id).deleteRecursively() // an earlier version, if it was sent here again after being deleted
        Files.move(dir(id).toPath(), File(trashDir, id).toPath())
        refresh()
    }

    @Synchronized
    fun restore(id: String) {
        require(ID_PATTERN.matches(id)) { "Invalid recording id" }
        Files.move(File(trashDir, id).toPath(), dir(id).toPath())
        read(metaFile(id), Recording.serializer())?.let { add(it.copy(deletedAtMs = null)) }
        refresh()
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
        for (folder in trashDir.listFiles().orEmpty()) {
            val deletedAt = read(File(folder, "recording.json"), Recording.serializer())?.deletedAtMs ?: continue
            if (deletedAt < limit) deleteForever(folder.name)
        }
    }

    fun transcript(id: String): Transcript? = read(transcriptFile(id), Transcript.serializer())

    @Synchronized
    fun saveTranscript(id: String, transcript: Transcript) {
        if (!dir(id).exists()) return
        write(transcriptFile(id), Transcript.serializer(), transcript)
        refresh()
    }

    fun summary(id: String): String? = summaryFile(id).takeIf { it.exists() }?.readText()

    @Synchronized
    fun saveSummary(id: String, summary: String) {
        if (!dir(id).exists()) return
        writeAtomically(summaryFile(id), summary)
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
            saveVoices(_voices.value.filterNot { it.name.equals(clean, ignoreCase = true) } + KnownVoice(clean, speaker.voiceprint))
        }
    }

    /** Adds voices named on another device, without overwriting ones named here. */
    @Synchronized
    fun addVoices(voices: List<KnownVoice>) {
        val new = voices.filter { incoming -> _voices.value.none { it.name.equals(incoming.name, ignoreCase = true) } }
        if (new.isNotEmpty()) saveVoices(_voices.value + new)
    }

    fun forgetVoice(name: String) = saveVoices(_voices.value.filterNot { it.name == name })

    @Synchronized
    private fun saveVoices(voices: List<KnownVoice>) {
        write(voicesFile, ListSerializer(KnownVoice.serializer()), voices)
        _voices.value = voices
    }

    @Synchronized
    fun updateSettings(change: (Settings) -> Settings) {
        val changed = change(_settings.value)
        write(settingsFile, Settings.serializer(), changed)
        _settings.value = changed
    }

    /** Recordings with no duration were cut short. Their audio is still good up to the last second. */
    private fun recoverInterrupted() {
        for (folder in recordingsDir.listFiles().orEmpty()) {
            val id = folder.name.takeIf(ID_PATTERN::matches) ?: continue
            val known = read(metaFile(id), Recording.serializer())
            if (known?.durationMs != null) continue
            try {
                val audio = audioFile(id)
                val duration = if (audio.exists()) OggOpusReader.durationMs(audio) else 0
                if (duration > 0) write(metaFile(id), Recording.serializer(), (known ?: rebuild(id)).copy(durationMs = duration))
            } catch (_: IOException) {
                // Leaves the files alone. The next start tries again.
            }
        }
    }

    private fun rebuild(id: String): Recording {
        val started = runCatching {
            LocalDateTime.parse(id.take(15), DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")).atZone(ZoneId.systemDefault()).toInstant()
        }.getOrDefault(Instant.now())
        return Recording(id, "Recovered, ${defaultTitle(RecordingKind.Class, started)}", RecordingKind.Class, started.toEpochMilli())
    }

    private fun readAll() = recordingsDir.listFiles().orEmpty().mapNotNull { read(File(it, "recording.json"), Recording.serializer()) }

    @Synchronized
    private fun refresh() {
        _items.value = readAll().sortedByDescending { it.createdAtMs }.map {
            LibraryItem(it, transcriptFile(it.id).exists(), summaryFile(it.id).exists())
        }
        _trash.value = trashDir.listFiles().orEmpty().mapNotNull { read(File(it, "recording.json"), Recording.serializer()) }
            .sortedByDescending { it.deletedAtMs }
    }

    private fun <T> read(file: File, serializer: KSerializer<T>): T? =
        if (file.exists()) runCatching { JSON.decodeFromString(serializer, file.readText()) }.getOrNull() else null

    private fun <T> write(file: File, serializer: KSerializer<T>, value: T) =
        writeAtomically(file, JSON.encodeToString(serializer, value))

    private fun writeAtomically(file: File, text: String) {
        val temp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(temp).use {
            it.write(text.encodeToByteArray())
            it.fd.sync() // otherwise a dead battery can leave an empty file under the final name
        }
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        val JSON = Json { ignoreUnknownKeys = true; prettyPrint = true }
        const val KEEP_DELETED_DAYS = 30
        private const val CONTINUE_WITHIN_MS = 15 * 60_000L
        private const val RESERVE_BYTES = 32 shl 20
        private const val ID_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
        private val ID_PATTERN = Regex("[0-9]{8}-[0-9]{6}-[a-z0-9]{4}")

        fun defaultTitle(kind: RecordingKind, at: Instant): String =
            "${kind.label}, ${DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault()).format(at)}"
    }
}
