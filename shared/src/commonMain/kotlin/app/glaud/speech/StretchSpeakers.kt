package app.glaud.speech
import app.glaud.Speaker
import app.glaud.audio.OggOpusReader
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.toFloats
import java.io.File
internal data class SpeechStretch(val startMs: Long, val endMs: Long, val speaker: Int? = null)
private const val PAUSE_MS = 400L
private const val MAX_STRETCH_MS = 4_000L
private const val MIN_STRETCH_MS = 1_500L
internal fun cutSpeech(words: List<Word>): List<SpeechStretch> {
    if (words.isEmpty()) return emptyList()
    val groups = mutableListOf<List<Word>>()
    var group = mutableListOf<Word>()
    for (word in words) {
        if (group.isNotEmpty() && word.startMs - group.last().endMs >= PAUSE_MS) {
            groups += group
            group = mutableListOf()
        }
        group += word
    }
    groups += group
    val merged = mutableListOf<List<Word>>()
    for (part in groups.flatMap(::splitLong)) {
        val previous = merged.lastOrNull()
        val near = previous != null && part.first().startMs - previous.last().endMs < PAUSE_MS
        if (previous != null && near && (part.durationMs() < MIN_STRETCH_MS || previous.durationMs() < MIN_STRETCH_MS) &&
            part.last().endMs - previous.first().startMs <= MAX_STRETCH_MS) {
            merged[merged.lastIndex] = previous + part
        } else {
            merged += part
        }
    }
    return merged.map { SpeechStretch(it.first().startMs, it.last().endMs) }
}
private fun List<Word>.durationMs() = last().endMs - first().startMs
private fun splitLong(words: List<Word>): List<List<Word>> {
    if (words.durationMs() <= MAX_STRETCH_MS) return listOf(words)
    val result = mutableListOf<List<Word>>()
    var start = 0
    var index = 1
    var longestPause = -1L
    var longestPauseAt = -1
    while (index < words.size) {
        val pause = words[index].startMs - words[index - 1].endMs
        if (pause > longestPause) {
            longestPause = pause
            longestPauseAt = index
        }
        if (words[index].endMs - words[start].startMs <= MAX_STRETCH_MS) {
            index++
            continue
        }
        val at = if (longestPauseAt > start) longestPauseAt else index
        result += words.subList(start, at)
        start = at
        longestPause = -1
        longestPauseAt = -1
        index = start + 1
    }
    if (start < words.size) result += words.subList(start, words.size)
    return result
}
internal fun findStretchSpeakers(file: File, words: List<Word>, models: SpeechModels, knownVoices: List<KnownVoice>, onSamples: (Long) -> Unit): Pair<List<SpeechStretch>, List<Speaker>> {
    val stretches = cutSpeech(words)
    val linker = SpeakerLinker(knownVoices)
    val samples = mutableListOf<Int?>()
    models.voiceprintReader().use { reader ->
        for (stretch in stretches) {
            val print = reader.read(readStretch(file, stretch))
            samples += print?.takeIf { it.isNotEmpty() && it.all { value -> value.isFinite() } }?.let { linker.add(it, stretch.endMs - stretch.startMs) }
            onSamples(stretch.endMs * SAMPLE_RATE / 1000)
        }
    }
    onSamples((OggOpusReader.durationMs(file) * SAMPLE_RATE / 1000).coerceAtLeast(1))
    val linked = linker.link()
    return stretches.mapIndexed { index, stretch ->
        stretch.copy(speaker = samples[index]?.let { linked.speakerOf.getOrNull(it) })
    } to linked.speakers
}
internal fun assignStretchSpeakers(words: List<Word>, stretches: List<SpeechStretch>): List<Pair<Word, Int?>> {
    var next = 0
    return words.map { word ->
        while (next < stretches.size && stretches[next].endMs < word.startMs) next++
        val stretch = stretches.getOrNull(next)?.takeIf { word.startMs in it.startMs..it.endMs }
        word to stretch?.speaker
    }
}
private fun readStretch(file: File, stretch: SpeechStretch): FloatArray {
    val count = ((stretch.endMs - stretch.startMs) * SAMPLE_RATE / 1000).toInt().coerceAtLeast(0)
    val result = FloatArray(count)
    var filled = 0
    OggOpusReader(file, stretch.startMs).use { audio ->
        while (filled < count) {
            val samples = audio.read()?.toFloats() ?: break
            val n = minOf(count - filled, samples.size)
            samples.copyInto(result, filled, 0, n)
            filled += n
        }
    }
    return result.copyOf(filled)
}
