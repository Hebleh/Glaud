package app.glaud.data

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

/**
 * How someone sounds, and who that is. Nobody sounds the same in every room, so there can be several of these for one name.
 *
 * Paired devices also tell each other what was forgotten. A name without a voiceprint stands for a person whose older
 * voiceprints do not count any more, and a voiceprint without a name for somebody nobody knows.
 */
@Serializable
data class KnownVoice(
    val name: String,
    val voiceprint: List<Float>,
    /** When someone said so. */
    val namedAtMs: Long = 0,
)

/** What the user is called among the speakers. */
const val ME = "Me"

/** From here on, two voiceprints belong to the same person. */
const val SAME_VOICE = 0.5f

/** How alike two voices are: 1 is the same one, and strangers are around 0. */
internal fun likeness(a: FloatArray, b: FloatArray): Float {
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

/** The name that belongs to the most similar one of [voices], or null if nobody sounds like that. */
private fun Speaker.nameAmong(voices: List<Pair<String, FloatArray>>): String? {
    val print = voiceprint.toFloatArray()
    return voices.map { (name, voice) -> name to likeness(voice, print) }.maxByOrNull { it.second }?.takeIf { it.second >= SAME_VOICE }?.first
}

/** Names the speakers who sound like someone known. What the user said about this very recording comes first. */
fun Transcript.recognize(voices: List<KnownVoice>): Transcript {
    if (voices.isEmpty() || speakers.none { it.name == null }) return this
    val known = voices.map { it.name to it.voiceprint.toFloatArray() }
    return copy(speakers = speakers.map { if (it.name == null) it.copy(name = it.nameAmong(known)) else it })
}

/** Keeps the names that the user gave the speakers in an [earlier] transcript of the same recording. */
fun Transcript.withNamesFrom(earlier: Transcript?): Transcript {
    val named = earlier?.speakers.orEmpty().filter { it.name != null }.map { it.name!! to it.voiceprint.toFloatArray() }
    return copy(speakers = speakers.map { it.copy(name = it.nameAmong(named) ?: it.name) })
}

/** Names those who were talking when the user tapped a name. A moment when several were talking says nothing. */
fun Transcript.withNamesFrom(taps: List<Talking>): Transcript {
    val talked = HashMap<Pair<Int, String>, Long>()
    for (tap in taps) {
        val heard = talkTimes(tap.atMs - BEFORE_TAP_MS, tap.atMs + AFTER_TAP_MS)
        val (speaker, ms) = heard.maxByOrNull { it.value } ?: continue
        if (ms > heard.values.sum() * 0.6) talked.merge(speaker to tap.name, ms, Long::plus)
    }
    val names = HashMap<Int, String>()
    for ((who, _) in talked.entries.sortedByDescending { it.value }) if (who.first !in names && who.second !in names.values) names[who.first] = who.second
    return copy(speakers = speakers.map { it.copy(name = names[it.id] ?: it.name) })
}

// People tap a name a moment after that person has begun. In a discussion, someone else had the word shortly before.
private const val BEFORE_TAP_MS = 3_000L
private const val AFTER_TAP_MS = 1_000L
