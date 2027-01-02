package app.glaud.speech

import app.glaud.audio.SAMPLE_RATE

/**
 * Cuts a stream into chunks for the recognizer and drops stretches with no speech.
 *
 * Chunks never exceed [MAX_CHUNK]. On longer ones the recognizer starts to lose the opening words, and a
 * lecturer can easily talk for a minute without a real pause. When no pause turns up, the cut is made at the
 * quietest moment, so it does not land inside a word.
 *
 * @param start the position in the recording of the first sample that it gets
 */
internal class SpeechChunker(private val detector: SpeechDetector, private var start: Long = 0) {
    private var buffer = FloatArray(MAX_CHUNK + SAMPLE_RATE)
    private var filled = 0
    private var analyzed = 0
    private val speech = ArrayDeque<Boolean>() // one flag per analyzed window

    fun add(samples: FloatArray): List<SpeechChunk> = buildList {
        var offset = 0
        while (offset < samples.size) {
            val n = minOf(WINDOW, samples.size - offset)
            samples.copyInto(buffer, filled, offset, offset + n)
            filled += n
            offset += n
            while (filled - analyzed >= WINDOW) {
                val probability = detector.speechProbability(buffer.copyOfRange(analyzed, analyzed + WINDOW))
                speech += probability >= THRESHOLD
                analyzed += WINDOW
                cut()?.let(::add)
            }
        }
    }

    fun finish(): List<SpeechChunk> = listOfNotNull(take(filled))

    private fun cut(): SpeechChunk? {
        val lastSpeech = speech.lastIndexOf(true)
        if (lastSpeech < 0) {
            if (analyzed > LEAD_IN + WINDOW) drop(WINDOW)
            return null
        }
        val pause = analyzed - (lastSpeech + 1) * WINDOW
        return when {
            pause >= LONG_PAUSE || (pause >= SHORT_PAUSE && analyzed >= GOOD_CHUNK) -> take(analyzed - pause / 2 / WINDOW * WINDOW)
            analyzed >= MAX_CHUNK -> take(quietestPoint())
            else -> null
        }
    }

    /** The middle of the quietest 160 ms in the second half of the buffer. */
    private fun quietestPoint(): Int {
        val energy = (0 until analyzed / WINDOW).map { w ->
            var sum = 0f
            for (i in w * WINDOW until (w + 1) * WINDOW) sum += buffer[i] * buffer[i]
            sum
        }
        val best = (energy.size / 2 until energy.size - 5).minBy { w -> (w until w + 5).sumOf { energy[it].toDouble() } }
        return (best + 2) * WINDOW
    }

    private fun take(count: Int): SpeechChunk? {
        val windows = minOf(count / WINDOW, speech.size)
        val spoken = speech.take(windows).count { it }
        val chunk = if (spoken >= MIN_SPEECH_WINDOWS) SpeechChunk(start, buffer.copyOf(count)) else null
        drop(count)
        return chunk
    }

    private fun drop(count: Int) {
        buffer.copyInto(buffer, 0, count, filled)
        filled -= count
        start += count
        analyzed = maxOf(0, analyzed - count)
        repeat(minOf(count / WINDOW, speech.size)) { speech.removeFirst() }
    }

    companion object {
        const val WINDOW = 512 // fixed by the speech detection model
        const val MAX_CHUNK = 24 * SAMPLE_RATE / WINDOW * WINDOW
        private const val GOOD_CHUNK = 8 * SAMPLE_RATE
        private const val LEAD_IN = SAMPLE_RATE * 8 / 10 // the detector reacts late, so keep what came just before
        private const val SHORT_PAUSE = SAMPLE_RATE
        private const val LONG_PAUSE = 3 * SAMPLE_RATE
        private const val MIN_SPEECH_WINDOWS = 5
        private const val THRESHOLD = 0.3f // low, to catch faint speech from across a room
    }
}
