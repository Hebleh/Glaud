package app.glaud.speech

import app.glaud.audio.OggOpusReader
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.SpeechLeveler
import app.glaud.audio.toFloats
import app.glaud.data.KnownVoice
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Turns a recording into a transcript. Audio is streamed, so memory use does not grow with its length,
 * and each model is closed before the next one opens. At each of the [breaks], something may be missing, or another device
 * went on. So a new paragraph begins there.
 */
class Transcriber(private val models: SpeechModels, private val knownVoices: List<KnownVoice> = emptyList(), private val breaks: List<Long> = emptyList()) {

    /**
     * [onText] gets the plain text as soon as it is complete. Everything after that only improves it: the [terms] are
     * corrected, then the speakers are worked out. If one of those fails, the transcript goes without it.
     * [onProgress] gets values from 0 to 1 and may throw a [CancellationException] to stop.
     */
    fun transcribe(
        file: File, labelSpeakers: Boolean, checkpoint: Checkpoint? = null, terms: List<String> = emptyList(),
        onText: (Transcript) -> Unit = {}, onProgress: (Float) -> Unit = {},
    ): Transcript {
        val totalSamples = (OggOpusReader.durationMs(file) * SAMPLE_RATE / 1000).coerceAtLeast(1)
        val shares = listOf(4f, if (terms.isEmpty()) 0f else 5f, if (labelSpeakers) 3f else 0f) // about how long each step takes
        fun progressIn(step: Int) = { sample: Long -> onProgress((shares.take(step).sum() + shares[step] * sample / totalSamples) / shares.sum()) }

        val heard = recognizeWords(file, totalSamples, checkpoint, progressIn(0))
        onText(Transcript(buildSegments(heard.map { it to null }, breaks)))
        val words = if (terms.isEmpty()) heard else ifPossible { correctTerms(file, heard, terms, progressIn(1)) } ?: heard
        val labelled = if (labelSpeakers && words.isNotEmpty()) ifPossible { labelSpeakers(file, words, progressIn(2)) } else null
        return labelled ?: Transcript(buildSegments(words.map { it to null }, breaks))
    }

    private fun <T> ifPossible(step: () -> T): T? = try {
        step()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) { // includes OutOfMemoryError
        null
    }

    private fun recognizeWords(file: File, totalSamples: Long, checkpoint: Checkpoint?, onSamples: (Long) -> Unit): List<Word> {
        val saved = checkpoint?.load()
        val words = ArrayList<Word>(saved?.words.orEmpty())
        val from = saved?.nextSample ?: 0
        if (from >= totalSamples) return words
        models.recognizer().use { recognizer ->
            eachChunk(file, from, onSamples) { chunk ->
                val found = recognizer.words(chunk)
                words += found
                checkpoint?.add(chunk.startSample + chunk.samples.size, found)
            }
        }
        checkpoint?.add(totalSamples, emptyList()) // nothing is left, even if the recording ends in silence
        return words
    }

    /** Listens to everything once more, now for the [terms], and corrects the [words] that are among them. */
    private fun correctTerms(file: File, words: List<Word>, terms: List<String>, onSamples: (Long) -> Unit): List<Word> {
        val recognizer = models.recognizer(terms) ?: return words
        val result = ArrayList<Word>()
        var next = 0
        fun wordsBefore(ms: Long): List<Word> {
            val from = next
            while (next < words.size && words[next].startMs < ms) next++
            return words.subList(from, next)
        }
        recognizer.use {
            eachChunk(file, 0, onSamples) { chunk ->
                result += wordsBefore(chunk.startMs)
                val first = wordsBefore(chunk.endMs)
                if (first.isNotEmpty()) result += takeTerms(first, recognizer.words(chunk), terms)
            }
        }
        return result + wordsBefore(Long.MAX_VALUE)
    }

    private fun Recognizer.words(chunk: SpeechChunk) = joinTokens(recognize(chunk.samples), chunk.startMs, chunk.endMs)

    /** Hands over all speech from sample [from] on, in pieces that end where people pause. */
    private fun eachChunk(file: File, from: Long, onSamples: (Long) -> Unit, use: (SpeechChunk) -> Unit) {
        // Start a little early, so the volume is already right when the new part begins.
        val warmUp = SAMPLE_RATE * WARM_UP_SECONDS.toLong()
        var position = (from - warmUp).coerceAtLeast(0) / SAMPLE_RATE * SAMPLE_RATE
        models.speechDetector().use { detector ->
            val chunker = SpeechChunker(detector, from)
            levelledBlocks(file, SAMPLE_RATE, position * 1000 / SAMPLE_RATE) { block ->
                val skip = (from - position).coerceIn(0, block.size.toLong()).toInt()
                if (skip < block.size) chunker.add(if (skip == 0) block else block.copyOfRange(skip, block.size)).forEach(use)
                position += block.size
                onSamples(position)
            }
            chunker.finish().forEach(use)
        }
    }

    private fun labelSpeakers(file: File, words: List<Word>, onSamples: (Long) -> Unit): Transcript {
        val (labelled, speakers) = findSpeakers(file, words, onSamples)
        return numberByFirstAppearance(Transcript(buildSegments(finishSentences(smooth(labelled)), breaks), speakers))
    }

    /** Takes a voiceprint of every few seconds of speech. Those that are alike belong to the same person. */
    private fun findSpeakers(file: File, words: List<Word>, onSamples: (Long) -> Unit): Pair<List<Pair<Word, Int?>>, List<Speaker>> {
        val stretches = cutSpeech(words)
        val linker = SpeakerLinker(knownVoices)
        val prints = ArrayList<Int?>()
        models.voiceprintReader().use { reader ->
            eachStretch(file, stretches) { stretch, sound ->
                val print = reader.read(sound)?.takeIf { it.isNotEmpty() && it.all(Float::isFinite) } // a cough has none
                prints += print?.let { linker.add(it, stretch.last().endMs - stretch.first().startMs) }
                onSamples(stretch.last().endMs * SAMPLE_RATE / 1000)
            }
        }
        val linked = linker.link()
        return stretches.zip(prints).flatMap { (stretch, print) -> stretch.map { it to print?.let(linked.speakerOf::get) } } to linked.speakers
    }

    /** Reads the file once, however many [stretches] there are, and hands over the sound of each. */
    private fun eachStretch(file: File, stretches: List<List<Word>>, use: (List<Word>, FloatArray) -> Unit) {
        val left = ArrayDeque(stretches)
        var sound = FloatArray(0)
        var position = 0L
        levelledBlocks(file, SAMPLE_RATE) { block ->
            while (left.isNotEmpty()) {
                val start = left.first().first().startMs * SAMPLE_RATE / 1000 + sound.size
                val end = left.first().last().endMs * SAMPLE_RATE / 1000
                val from = (start - position).coerceIn(0, block.size.toLong()).toInt()
                val to = (end - position).coerceIn(from.toLong(), block.size.toLong()).toInt()
                sound += block.copyOfRange(from, to)
                if (end > position + block.size) break // it goes on in the next block
                use(left.removeFirst(), sound)
                sound = FloatArray(0)
            }
            position += block.size
        }
        while (left.isNotEmpty()) { // the last word can end a moment after the sound does
            use(left.removeFirst(), sound)
            sound = FloatArray(0)
        }
    }

    /** Brings everything to the same volume. After a break, that begins anew, because another device can be much farther away. */
    private fun levelledBlocks(file: File, blockSize: Int, startMs: Long = 0, onBlock: (FloatArray) -> Unit) {
        var leveler = SpeechLeveler()
        var position = startMs * SAMPLE_RATE / 1000
        fun level(samples: FloatArray): FloatArray {
            var from = 0
            for (to in breaks.map { (it * SAMPLE_RATE / 1000 - position).toInt() }.filter { it in samples.indices }.sorted()) {
                leveler.process(samples, from, to)
                leveler = SpeechLeveler()
                from = to
            }
            position += samples.size
            return leveler.process(samples, from)
        }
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
                        onBlock(level(block.copyOf()))
                        filled = 0
                    }
                }
            }
        }
        if (filled > 0) onBlock(level(block.copyOf(filled)))
    }

    private companion object {
        const val WARM_UP_SECONDS = 30
    }
}

private const val PAUSE_MS = 400L
private const val SHORTEST_STRETCH_MS = 1_000L // less than that says little about a voice
private const val LONGEST_STRETCH_MS = 4_000L

/**
 * Cuts where people pause or end a sentence, because that is where one stops and another begins, and otherwise after a
 * few seconds. A short "Yes." belongs to what follows.
 */
internal fun cutSpeech(words: List<Word>): List<List<Word>> {
    val stretches = ArrayList<ArrayList<Word>>()
    for (word in words) {
        val current = stretches.lastOrNull()
        val from = current?.first()?.startMs ?: 0
        val isNew = current == null || word.startMs - current.last().endMs >= PAUSE_MS || word.endMs - from > LONGEST_STRETCH_MS ||
            current.last().endsSentence && current.last().endMs - from >= SHORTEST_STRETCH_MS
        if (isNew) stretches += arrayListOf(word) else current += word
    }
    return stretches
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

/** Groups words into readable paragraphs that break on speaker changes, long pauses, [breaks] and finished sentences. */
internal fun buildSegments(words: List<Pair<Word, Int?>>, breaks: List<Long> = emptyList()): List<Segment> {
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
            val broken = breaks.any { it > last.startMs && it <= word.startMs }
            if (changed || broken || pause >= 3_000 || (sentenceEnded && length >= 20_000) || length >= 60_000) flush()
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
