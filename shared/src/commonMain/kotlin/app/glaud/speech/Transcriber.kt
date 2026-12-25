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
        val share = if (labelSpeakers) 0.8f else 1f
        val words = recognizeWords(file, totalSamples, checkpoint) { onProgress(share * it / totalSamples) }
        val text = Transcript(buildSegments(words.map { it to null }))
        onText(text)
        if (!labelSpeakers || words.isEmpty()) return text
        return try {
            val (labelled, speakers) = findSpeakers(file, words) { onProgress(share + (1 - share) * it / totalSamples) }
            numberByFirstAppearance(Transcript(buildSegments(finishSentences(smooth(labelled))), speakers))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) { // includes OutOfMemoryError
            text
        }
    }

    private fun recognizeWords(file: File, totalSamples: Long, checkpoint: Checkpoint?, onSamples: (Long) -> Unit): List<Word> {
        val saved = checkpoint?.load()
        val words = ArrayList<Word>(saved?.words.orEmpty())
        val from = saved?.nextSample ?: 0
        if (from >= totalSamples) return words
        // Start a little early, so the volume is already right when the new part begins.
        val warmUp = SAMPLE_RATE * WARM_UP_SECONDS.toLong()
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
        checkpoint?.add(totalSamples, emptyList()) // nothing is left, even if the recording ends in silence
        return words
    }

    private fun Recognizer.words(chunk: SpeechChunk, from: Long): List<Word> {
        val offsetMs = (from + chunk.startSample) * 1000 / SAMPLE_RATE
        val chunkEndMs = offsetMs + chunk.samples.size * 1000L / SAMPLE_RATE
        return joinTokens(recognize(chunk.samples), offsetMs, chunkEndMs)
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
        const val WARM_UP_SECONDS = 30
    }
}

private const val PAUSE_MS = 400L
private const val LONGEST_STRETCH_MS = 4_000L

/** Cuts where people pause, because that is where one stops and another begins, and otherwise after a few seconds. */
internal fun cutSpeech(words: List<Word>): List<List<Word>> {
    val stretches = ArrayList<ArrayList<Word>>()
    for (word in words) {
        val current = stretches.lastOrNull()
        val goesOn = current != null && word.startMs - current.last().endMs < PAUSE_MS && word.endMs - current.first().startMs <= LONGEST_STRETCH_MS
        if (goesOn) current += word else stretches += arrayListOf(word)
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
