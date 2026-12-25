package app.glaud.speech

import java.io.File
import java.io.FileOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val checkpointJson = Json { ignoreUnknownKeys = true }

/**
 * The words so far, saved as they are recognized. Transcribing a lecture takes minutes, and the device can stop it at any
 * time, for example because the next class starts. The next attempt carries on from here, so that nothing is done twice.
 */
class Checkpoint(private val file: File) {
    @Serializable
    private class SavedWord(val text: String, val startMs: Long, val endMs: Long)

    /** [next] is the first sample that has not been looked at. */
    @Serializable
    private class Entry(val next: Long, val words: List<SavedWord>? = null)

    class Progress(val nextSample: Long, val words: List<Word>)

    fun load(): Progress {
        if (!file.exists()) return Progress(0, emptyList())
        // The last line can be cut off if the app was killed while writing it.
        val entries = file.readLines().map { line ->
            runCatching { checkpointJson.decodeFromString(Entry.serializer(), line) }.getOrNull()
        }.takeWhile { it != null }.filterNotNull().filter { it.words != null }
        file.writeText(entries.joinToString("") { checkpointJson.encodeToString(Entry.serializer(), it) + "\n" })
        return Progress(
            entries.lastOrNull()?.next ?: 0,
            entries.flatMap { entry -> entry.words.orEmpty().map { Word(it.text, it.startMs, it.endMs) } },
        )
    }

    fun add(nextSample: Long, words: List<Word>) {
        val entry = Entry(nextSample, words.map { SavedWord(it.text, it.startMs, it.endMs) })
        FileOutputStream(file, true).use { it.write((checkpointJson.encodeToString(Entry.serializer(), entry) + "\n").encodeToByteArray()) }
    }
}
