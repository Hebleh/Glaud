package app.glaud.store

import app.glaud.Transcript
import app.glaud.audio.OggOpusReader
import app.glaud.speech.KnownVoice
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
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
)

/** A recording plus what has been produced from it so far. */
data class LibraryItem(val recording: Recording, val hasTranscript: Boolean, val hasSummary: Boolean)

/**
 * Everything the app knows, stored as plain files so it stays readable without the app:
 * `recordings/<id>/{recording.json, audio.opus, transcript.json, summary.md}`.
 */
class Library(val root: File) {
    private val recordingsDir = File(root, "recordings").apply { mkdirs() }
    private val voicesFile = File(root, "voices.json")
    private val settingsFile = File(root, "settings.json")

    private val _items = MutableStateFlow<List<LibraryItem>>(emptyList())
    val items: StateFlow<List<LibraryItem>> = _items.asStateFlow()

    private val _settings = MutableStateFlow(read(settingsFile, Settings.serializer()) ?: Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _voices = MutableStateFlow(read(voicesFile, ListSerializer(KnownVoice.serializer())) ?: emptyList())
    val voices: StateFlow<List<KnownVoice>> = _voices.asStateFlow()

    init {
        recoverInterrupted()
        refresh()
    }

    fun audioFile(id: String) = File(dir(id), "audio.opus")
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

    @Synchronized
    fun delete(id: String) {
        dir(id).deleteRecursively()
        refresh()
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
        for (recording in readAll()) {
            if (recording.durationMs != null) continue
            val audio = audioFile(recording.id)
            val duration = if (audio.exists()) OggOpusReader.durationMs(audio) else 0
            if (duration > 0) {
                write(metaFile(recording.id), Recording.serializer(), recording.copy(durationMs = duration))
            }
        }
    }

    private fun readAll() = recordingsDir.listFiles().orEmpty().mapNotNull { read(File(it, "recording.json"), Recording.serializer()) }

    @Synchronized
    private fun refresh() {
        _items.value = readAll().sortedByDescending { it.createdAtMs }.map {
            LibraryItem(it, transcriptFile(it.id).exists(), summaryFile(it.id).exists())
        }
    }

    private fun <T> read(file: File, serializer: KSerializer<T>): T? =
        if (file.exists()) runCatching { JSON.decodeFromString(serializer, file.readText()) }.getOrNull() else null

    private fun <T> write(file: File, serializer: KSerializer<T>, value: T) =
        writeAtomically(file, JSON.encodeToString(serializer, value))

    private fun writeAtomically(file: File, text: String) {
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(text)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        val JSON = Json { ignoreUnknownKeys = true; prettyPrint = true }
        private const val ID_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
        private val ID_PATTERN = Regex("[0-9]{8}-[0-9]{6}-[a-z0-9]{4}")

        fun defaultTitle(kind: RecordingKind, at: Instant): String =
            "${kind.label}, ${DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault()).format(at)}"
    }
}
