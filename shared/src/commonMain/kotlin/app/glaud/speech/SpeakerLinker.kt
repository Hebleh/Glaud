package app.glaud.speech

import app.glaud.data.KnownVoice
import app.glaud.data.SAME_VOICE
import app.glaud.data.Speaker
import app.glaud.data.likeness
import kotlin.math.sqrt

/**
 * Finds out which of many short stretches of speech belong to the same person. The [knownVoices] only matter for someone
 * who says little, see [app.glaud.data.recognize] for the names.
 */
internal class SpeakerLinker(private val knownVoices: List<KnownVoice>) {
    private class Sample(val print: FloatArray, val speechMs: Long)
    private class Voice(val sum: FloatArray, var speechMs: Long)

    /** [speakerOf] gives the speaker for each sample, in the order added. Null for coughs and noise. */
    class Result(val speakerOf: List<Int?>, val speakers: List<Speaker>)

    private val samples = ArrayList<Sample>()

    /** Adds one stretch and returns its position in [Result.speakerOf]. */
    fun add(voiceprint: FloatArray, speechMs: Long): Int {
        samples += Sample(normalize(voiceprint), speechMs)
        return samples.lastIndex
    }

    fun link(): Result {
        val voices = ArrayList<Voice>()
        val voiceOf = IntArray(samples.size)
        // Longest first: long samples give steady voiceprints, which the short ones can then be compared with.
        for (index in samples.indices.sortedByDescending { samples[it].speechMs }) {
            val sample = samples[index]
            val best = voices.indices.maxByOrNull { likeness(voices[it].sum, sample.print) }?.takeIf { likeness(voices[it].sum, sample.print) >= SAME_VOICE }
            if (best == null) voices += Voice(FloatArray(sample.print.size), 0)
            voiceOf[index] = best ?: voices.lastIndex
            val voice = voices[voiceOf[index]]
            for (i in sample.print.indices) voice.sum[i] += sample.print[i] * sample.speechMs
            voice.speechMs += sample.speechMs
        }

        // A few seconds of speech, often with someone talking over it, makes a poor voiceprint. Holding it to the
        // same standard would turn one person into many, so scraps join the closest main voice more easily.
        val total = voices.sumOf { it.speechMs }
        val main = ArrayList<Int>()
        for (id in voices.indices.sortedByDescending { voices[it].speechMs }) {
            // One person can start out as two voices, which only turn out to be alike once there is more of both.
            val isNew = main.none { likeness(voices[it].sum, voices[id].sum) >= SAME_VOICE }
            if (isNew && voices[id].speechMs >= minOf(MAIN_VOICE_MS, total / 10)) main += id
        }
        val mergedInto = voices.indices.associateWith { id ->
            if (id in main) return@associateWith id
            val closest = main.maxByOrNull { likeness(voices[it].sum, voices[id].sum) }
            val alike = if (closest == null) 0f else likeness(voices[closest].sum, voices[id].sum)
            when {
                alike >= SAME_VOICE -> closest
                bestKnown(voices[id]) >= SAME_VOICE -> id // someone the user has named, who said little this time
                alike >= SCRAP_VOICE -> closest
                voices[id].speechMs >= minOf(MIN_SPEECH_MS, total / 10) -> id // short but different, such as a student's question
                else -> null
            }
        }
        val kept = mergedInto.values.filterNotNull().distinct().sorted()
        return Result(voiceOf.map { mergedInto[it] }, kept.map { Speaker(it, voiceprint = normalize(voices[it].sum).toList()) })
    }

    private fun bestKnown(voice: Voice) = knownVoices.maxOfOrNull { likeness(voice.sum, it.voiceprint.toFloatArray()) } ?: 0f

    companion object {
        private const val SCRAP_VOICE = 0.25f
        private const val MAIN_VOICE_MS = 20_000L
        private const val MIN_SPEECH_MS = 3_000L

        fun normalize(v: FloatArray): FloatArray {
            val length = sqrt(v.fold(0f) { s, x -> s + x * x })
            return if (length == 0f) v else FloatArray(v.size) { v[it] / length }
        }
    }
}
