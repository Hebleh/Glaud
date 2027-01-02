package app.glaud.store

import app.glaud.data.KnownVoice
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** The voices that have a name, in `voices.json`. A transcript is read with these names, so they count for older recordings too. */
class Voices(root: File) {
    private val stored = StoredValue(File(root, "voices.json"), ListSerializer(KnownVoice.serializer()), emptyList()) { all ->
        all.filter { it.name.isNotEmpty() && it.voiceprint.isNotEmpty() }
    }
    val all: StateFlow<List<KnownVoice>> get() = stored.value

    /** Also says what was forgotten. For the user's other devices, or it would come back from there. */
    val withForgotten: List<KnownVoice> get() = stored.everything

    /** From here or from another device. A voice belongs to whoever it was last said to be. */
    fun learn(voices: List<KnownVoice>) {
        val new = voices.map { it.copy(name = it.name.trim()) }.filter { it.name.isNotEmpty() || it.voiceprint.isNotEmpty() } - withForgotten.toSet()
        if (new.isNotEmpty()) stored.update { known ->
            val latest = (new + known).sortedByDescending { it.namedAtMs }.distinctBy { it.voiceprint.ifEmpty { it.name.lowercase() } }
            latest.groupBy { it.name.lowercase() }.values.flatMap(::whatStillCounts).take(MOST)
        }
    }

    /** Of everything that has the [same] name, the latest first. */
    private fun whatStillCounts(same: List<KnownVoice>): List<KnownVoice> {
        if (same.first().name.isEmpty()) return same
        val voices = same.takeWhile { it.voiceprint.isNotEmpty() }.take(MOST_FOR_ONE).map { it.copy(name = same.first().name) }
        return voices + listOfNotNull(same.find { it.voiceprint.isEmpty() })
    }

    fun forget(name: String) = learn(listOf(KnownVoice(name, emptyList(), System.currentTimeMillis())))

    /** This was not who it was said to be. */
    fun forget(voiceprint: List<Float>) {
        if (all.value.any { it.voiceprint == voiceprint }) learn(listOf(KnownVoice("", voiceprint, System.currentTimeMillis())))
    }

    fun rename(old: String, new: String) =
        learn(all.value.filter { it.name.equals(old, ignoreCase = true) }.map { it.copy(name = new, namedAtMs = System.currentTimeMillis()) })

    private companion object {
        const val MOST_FOR_ONE = 5
        const val MOST = 200 // all of them are sent along with every recording
    }
}
