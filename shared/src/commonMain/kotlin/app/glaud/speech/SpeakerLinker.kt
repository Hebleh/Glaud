package app.glaud.speech

import app.glaud.Speaker
import app.glaud.Transcript
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/** Someone the user has named. Recognized automatically in later recordings. */
@Serializable
data class KnownVoice(val name: String, val voiceprint: List<Float>)

/**
 * Long recordings are analyzed in blocks, and each block numbers its speakers from zero. This matches voices
 * across blocks, then against people the user has already named.
 */
internal class SpeakerLinker(private val knownVoices: List<KnownVoice>) {
    private class Sample(val print: FloatArray, val speechMs: Long)
    private class Voice(val sum: FloatArray, var speechMs: Long)

    /** [speakerOf] gives the speaker for each sample, in the order added. Null for coughs and noise. */
    class Result(val speakerOf: List<Int?>, val speakers: List<Speaker>)

    private val samples = ArrayList<Sample>()

    /** Adds one voice from one block and returns its position in [Result.speakerOf]. */
    fun add(voiceprint: FloatArray, speechMs: Long): Int {
        samples += Sample(normalize(voiceprint), speechMs)
        return samples.lastIndex
    }

    fun link(): Result {
        val voices = ArrayList<Voice>()
        val voiceOf = arrayOfNulls<Int>(samples.size)
        // Longest first: long samples give steady voiceprints, which the short ones can then be compared with.
        for (index in samples.indices.sortedByDescending { samples[it].speechMs }) {
            val sample = samples[index]
            val best = voices.indices.maxByOrNull { cosine(voices[it].sum, sample.print) }?.takeIf { cosine(voices[it].sum, sample.print) >= SAME_VOICE }
            if (best == null) {
                voices += Voice(FloatArray(sample.print.size) { sample.print[it] * sample.speechMs }, sample.speechMs)
                voiceOf[index] = voices.lastIndex
            } else {
                for (i in sample.print.indices) voices[best].sum[i] += sample.print[i] * sample.speechMs
                voices[best].speechMs += sample.speechMs
                voiceOf[index] = best
            }
        }

        // A few seconds of speech, often with someone talking over it, makes a poor voiceprint. Holding it to the
        // same standard would turn one person into many, so scraps join the closest main voice more easily.
        val total = voices.sumOf { it.speechMs }
        val main = voices.indices.filter { voices[it].speechMs >= minOf(MAIN_VOICE_MS, total / 10) }
        val mergedInto = voices.indices.associateWith { id ->
            if (id in main) return@associateWith id
            val closest = main.maxByOrNull { cosine(voices[it].sum, voices[id].sum) }
            when {
                bestKnown(voices[id]) >= SAME_VOICE -> id // someone the user has named, who said little this time
                closest != null && cosine(voices[closest].sum, voices[id].sum) >= SCRAP_VOICE -> closest
                voices[id].speechMs >= minOf(MIN_SPEECH_MS, total / 10) -> id // short but different, such as a student's question
                else -> null
            }
        }
        val kept = mergedInto.values.filterNotNull().distinct().sorted()
        val names = namesFor(kept, voices)
        return Result(voiceOf.map { mergedInto[it!!] }, kept.map { Speaker(it, names[it], normalize(voices[it].sum).toList()) })
    }

    private fun bestKnown(voice: Voice) = knownVoices.maxOfOrNull { cosine(voice.sum, it.voiceprint.toFloatArray()) } ?: 0f

    private fun namesFor(ids: List<Int>, voices: List<Voice>): Map<Int, String> {
        val matches = ids.flatMap { id -> knownVoices.map { known -> Triple(id, known.name, cosine(voices[id].sum, known.voiceprint.toFloatArray())) } }
            .filter { it.third >= SAME_VOICE }
            .sortedByDescending { it.third }
        val names = HashMap<Int, String>()
        for ((id, name, _) in matches) if (id !in names && name !in names.values) names[id] = name
        return names
    }

    companion object {
        const val SAME_VOICE = 0.5f
        private const val SCRAP_VOICE = 0.25f
        private const val MAIN_VOICE_MS = 20_000L
        private const val MIN_SPEECH_MS = 3_000L

        fun cosine(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size) return 0f // saved with a different voice model
            var dot = 0f
            var aa = 0f
            var bb = 0f
            for (i in a.indices) {
                dot += a[i] * b[i]
                aa += a[i] * a[i]
                bb += b[i] * b[i]
            }
            return if (aa == 0f || bb == 0f) 0f else dot / sqrt(aa * bb)
        }

        fun normalize(v: FloatArray): FloatArray {
            val length = sqrt(v.fold(0f) { s, x -> s + x * x })
            return if (length == 0f) v else FloatArray(v.size) { v[it] / length }
        }
    }
}

/** Keeps the names the user gave the speakers in an [earlier] transcript of the same recording. */
fun Transcript.withNamesFrom(earlier: Transcript?): Transcript {
    val named = earlier?.speakers.orEmpty().filter { it.name != null && it.voiceprint.isNotEmpty() }
    if (named.isEmpty()) return this
    return copy(speakers = speakers.map { speaker ->
        val alike = named.associateWith { SpeakerLinker.cosine(it.voiceprint.toFloatArray(), speaker.voiceprint.toFloatArray()) }
        val same = alike.maxBy { it.value }.takeIf { it.value >= SpeakerLinker.SAME_VOICE }
        if (same == null) speaker else speaker.copy(name = same.key.name)
    })
}
