package app.glaud.speech

import java.io.File
import java.io.FileOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What has been worked out so far, saved as it is produced. Transcribing a lecture takes minutes, and telling its
 * speakers apart takes longer. The device can stop both at any time, for example because the next class starts. The next
 * attempt carries on from here, so that nothing is done twice.
 */
class Checkpoint(private val file: File) {
    /** Someone who speaks in one block of the audio. Whether they also do in another is worked out at the end. */
    @Serializable
    class Voice(val print: List<Float>, val turns: List<Turn>)

    /** [next] is the first sample that has not been looked at, either for words or for voices. */
    @Serializable
    private class Entry(val next: Long, val words: List<Word>? = null, val voices: List<Voice>? = null)

    class Progress<T>(val nextSample: Long, val found: List<T>)

    fun words(): Progress<Word> = progress { it.words }
    fun voices(): Progress<Voice> = progress { it.voices }

    private fun <T> progress(part: (Entry) -> List<T>?): Progress<T> {
        val entries = load().filter { part(it) != null }
        return Progress(entries.lastOrNull()?.next ?: 0, entries.flatMap { part(it).orEmpty() })
    }

    private fun load(): List<Entry> {
        if (!file.exists()) return emptyList()
        // The last line can be cut off if the app was killed while writing it.
        val entries = file.readLines().map { runCatching { Json.decodeFromString(Entry.serializer(), it) }.getOrNull() }.takeWhile { it != null }.filterNotNull()
        file.writeText(entries.joinToString("") { Json.encodeToString(Entry.serializer(), it) + "\n" })
        return entries
    }

    fun addWords(nextSample: Long, words: List<Word>) = add(Entry(nextSample, words = words))

    /** Without the words there is nothing to go on from. */
    fun addVoices(nextSample: Long, voices: List<Voice>) {
        if (file.exists()) add(Entry(nextSample, voices = voices))
    }

    private fun add(entry: Entry) =
        FileOutputStream(file, true).use { it.write((Json.encodeToString(Entry.serializer(), entry) + "\n").encodeToByteArray()) }

    fun clear() {
        file.delete()
    }
}
