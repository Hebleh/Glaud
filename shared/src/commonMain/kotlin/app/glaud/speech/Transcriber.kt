package app.glaud.speech

import app.glaud.Segment
import app.glaud.Speaker
import app.glaud.Transcript
import app.glaud.audio.OggOpusReader
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.SpeechLeveler
import app.glaud.audio.toFloats
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Turns a recording into a transcript. Audio is streamed, so memory use does not grow with its length,
 * and each model is closed before the next one opens.
 */
class Transcriber(private val models: SpeechModels, private val knownVoices: List<KnownVoice> = emptyList()) {

    /**
     * [onText] gets the plain text as soon as it is complete, before the speakers are worked out. If working them out
     * fails, that text is the result. [onProgress] gets values from 0 to 1 and may throw a [CancellationException] to stop.
     */
    fun transcribe(
        file: File, labelSpeakers: Boolean, checkpoint: Checkpoint? = null, onText: (Transcript) -> Unit = {}, onProgress: (Float) -> Unit = {},
    ): Transcript {
        val totalSamples = (OggOpusReader.durationMs(file) * SAMPLE_RATE / 1000).coerceAtLeast(1)
        val share = if (labelSpeakers) 0.6f else 1f
        val words = recognizeWords(file, checkpoint) { onProgress(share * it / totalSamples) }
        val text = Transcript(buildSegments(words.map { it to null }))
        if (!labelSpeakers || words.isEmpty()) return text
        onText(text)
        return try {
            val (turns, speakers) = findSpeakers(file) { onProgress(share + (1 - share) * it / totalSamples) }
            val labelled = finishSentences(smooth(assignSpeakers(words, turns)))
            numberByFirstAppearance(Transcript(buildSegments(labelled), speakers))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) { // includes OutOfMemoryError
            text
        }
    }

    private fun recognizeWords(file: File, checkpoint: Checkpoint?, onSamples: (Long) -> Unit): List<Word> {
        val saved = checkpoint?.load()
        val words = ArrayList<Word>(saved?.words.orEmpty())
        // Start a little early, so the volume is already right when the new part begins.
        val warmUp = SAMPLE_RATE * WARM_UP_SECONDS.toLong()
        val from = saved?.nextSample ?: 0
        val readFrom = (from - warmUp).coerceAtLeast(0) / SAMPLE_RATE * SAMPLE_RATE
        models.speechDetector().use { detector ->
            models.recognizer().use { recognizer ->
                val chunker = SpeechChunker(detector)
                fun recognize(chunk: SpeechChunk) {
                    val found = recognizer.words(chunk, from)
                    words += found
                    checkpoint?.add(from + chunk.startSample + chunk.samples.size, found)
                }
                var position = readFrom
                levelledBlocks(file, SAMPLE_RATE, readFrom * 1000 / SAMPLE_RATE) { block ->
                    val skip = (from - position).coerceIn(0, block.size.toLong()).toInt()
                    if (skip < block.size) chunker.add(if (skip == 0) block else block.copyOfRange(skip, block.size)).forEach(::recognize)
                    position += block.size
                    onSamples(position)
                }
                chunker.finish().forEach(::recognize)
            }
        }
        return words
    }

    private fun Recognizer.words(chunk: SpeechChunk, from: Long): List<Word> {
        val offsetMs = (from + chunk.startSample) * 1000 / SAMPLE_RATE
        val chunkEndMs = offsetMs + chunk.samples.size * 1000L / SAMPLE_RATE
        return joinTokens(recognize(chunk.samples), offsetMs, chunkEndMs)
    }

    private fun findSpeakers(file: File, onSamples: (Long) -> Unit): Pair<List<Turn>, List<Speaker>> {
        val linker = SpeakerLinker(knownVoices)
        val turns = ArrayList<Turn>()
        models.turnDetector().use { detector ->
            models.voiceprintReader().use { reader ->
                var position = 0L
                levelledBlocks(file, SAMPLE_RATE * BLOCK_SECONDS) { block ->
                    val offsetMs = position * 1000 / SAMPLE_RATE
                    for ((_, own) in detector.turns(block).groupBy { it.speaker }) {
                        val print = reader.read(sampleOf(block, own)) ?: continue
                        val sample = linker.add(print, own.sumOf { it.endMs - it.startMs })
                        turns += own.map { Turn(it.startMs + offsetMs, it.endMs + offsetMs, sample) }
                    }
                    position += block.size
                    onSamples(position)
                }
            }
        }
        val linked = linker.link()
        val labelled = turns.mapNotNull { turn -> linked.speakerOf[turn.speaker]?.let { turn.copy(speaker = it) } }
        return labelled.sortedBy { it.startMs } to linked.speakers
    }

    /** Joins a speaker's longest turns, up to [VOICEPRINT_SECONDS]. More than that adds time but little accuracy. */
    private fun sampleOf(block: FloatArray, turns: List<Turn>): FloatArray {
        val budget = SAMPLE_RATE * VOICEPRINT_SECONDS
        val out = FloatArray(budget)
        var filled = 0
        for (turn in turns.sortedByDescending { it.endMs - it.startMs }) {
            val from = (turn.startMs * SAMPLE_RATE / 1000).toInt().coerceIn(0, block.size)
            val to = (turn.endMs * SAMPLE_RATE / 1000).toInt().coerceIn(from, block.size)
            val count = minOf(to - from, budget - filled)
            block.copyInto(out, filled, from, from + count)
            filled += count
            if (filled == budget) break
        }
        return out.copyOf(filled)
    }

    private fun levelledBlocks(file: File, blockSize: Int, startMs: Long = 0, onBlock: (FloatArray) -> Unit) {
        val leveler = SpeechLeveler()
        val block = FloatArray(blockSize)
        var filled = 0
        OggOpusReader(file, startMs).use { reader ->
            while (true) {
                val samples = reader.read()?.toFloats() ?: break
                var offset = 0
                while (offset < samples.size) {
                    val n = minOf(blockSize - filled, samples.size - offset)
                    samples.copyInto(block, filled, offset, offset + n)
                    filled += n
                    offset += n
                    if (filled == blockSize) {
                        onBlock(leveler.process(block.copyOf()))
                        filled = 0
                    }
                }
            }
        }
        if (filled > 0) onBlock(leveler.process(block.copyOf(filled)))
    }

    private companion object {
        const val BLOCK_SECONDS = 600
        const val VOICEPRINT_SECONDS = 30
        const val WARM_UP_SECONDS = 30
    }
}

/** The model returns word pieces. A piece that starts with a space (or `▁`) begins a new word. */
internal fun joinTokens(tokens: List<Token>, offsetMs: Long, chunkEndMs: Long): List<Word> {
    val words = ArrayList<Word>()
    val text = StringBuilder()
    var startMs = 0L
    fun flush(endMs: Long) {
        if (text.isNotBlank()) words += Word(text.toString().trim(), startMs, endMs)
        text.clear()
    }
    for (token in tokens) {
        val tokenMs = offsetMs + (token.startSeconds * 1000).toLong()
        val piece = token.text.replace('▁', ' ')
        if (piece.startsWith(' ') || text.isEmpty()) {
            flush(tokenMs)
            startMs = tokenMs
        }
        text.append(piece)
    }
    flush(chunkEndMs)
    return words
}

internal fun assignSpeakers(words: List<Word>, turns: List<Turn>): List<Pair<Word, Int?>> {
    var next = 0
    return words.map { word ->
        val middle = (word.startMs + word.endMs) / 2
        while (next < turns.size && turns[next].endMs + 1_000 < word.startMs) next++
        // Turns can overlap, so look a little past the first candidate and take the closest.
        val best = (next until minOf(next + 8, turns.size)).map { turns[it] }.minByOrNull { distance(it, middle) }
        word to best?.takeIf { distance(it, middle) <= 1_000 }?.speaker
    }
}

private fun distance(turn: Turn, ms: Long) = when {
    ms < turn.startMs -> turn.startMs - ms
    ms > turn.endMs -> ms - turn.endMs
    else -> 0
}

/** Removes one- and two-word flickers to another speaker in the middle of someone's sentence. */
internal fun smooth(words: List<Pair<Word, Int?>>): List<Pair<Word, Int?>> {
    val result = words.toMutableList()
    var runStart = 0
    while (runStart < result.size) {
        var runEnd = runStart
        while (runEnd < result.size && result[runEnd].second == result[runStart].second) runEnd++
        val before = result.getOrNull(runStart - 1)?.second
        val after = result.getOrNull(runEnd)?.second
        if (runEnd - runStart <= 2 && before != null && before == after) {
            for (i in runStart until runEnd) result[i] = result[i].first to before
        }
        runStart = runEnd
    }
    return result
}

/** Speaker changes are detected a word or two early, so hand the last few words of a sentence back to whoever began it. */
internal fun finishSentences(words: List<Pair<Word, Int?>>): List<Pair<Word, Int?>> {
    val result = words.toMutableList()
    for (i in 1 until result.size) {
        val speaker = result[i - 1].second
        if (result[i].second == speaker || result[i - 1].first.endsSentence) continue
        val end = (i until minOf(i + 3, result.size)).firstOrNull { result[it].first.endsSentence } ?: continue
        for (j in i..end) result[j] = result[j].first to speaker
    }
    return result
}

private val Word.endsSentence get() = text.last() in ".?!。？！"

/** Groups words into readable paragraphs that break on speaker changes, long pauses and finished sentences. */
internal fun buildSegments(words: List<Pair<Word, Int?>>): List<Segment> {
    val segments = ArrayList<Segment>()
    val current = ArrayList<Word>()
    var speaker: Int? = null
    fun flush() {
        if (current.isEmpty()) return
        segments += Segment(current.first().startMs, current.last().endMs, current.joinToString(" ") { it.text }, speaker)
        current.clear()
    }
    for ((word, by) in words) {
        val last = current.lastOrNull()
        if (last != null) {
            val length = word.startMs - current.first().startMs
            val sentenceEnded = last.endsSentence
            val changed = by != null && speaker != null && by != speaker
            val pause = word.startMs - last.endMs
            if (changed || pause >= 3_000 || (sentenceEnded && length >= 20_000) || length >= 60_000) flush()
        }
        if (current.isEmpty()) speaker = by else if (speaker == null) speaker = by
        current += word
    }
    flush()
    return segments
}

internal fun numberByFirstAppearance(transcript: Transcript): Transcript {
    val order = transcript.segments.mapNotNull { it.speaker }.distinct()
    return Transcript(
        segments = transcript.segments.map { s -> s.copy(speaker = s.speaker?.let(order::indexOf)) },
        speakers = order.mapIndexedNotNull { index, id -> transcript.speakers.find { it.id == id }?.copy(id = index) },
    )
}
