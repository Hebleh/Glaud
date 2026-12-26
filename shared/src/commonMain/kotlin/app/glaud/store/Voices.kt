package app.glaud.store

import app.glaud.data.KnownVoice
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** The voices that have a name, in `voices.json`. A transcript is read with these names, so they count for older recordings too. */
class Voices(root: File) {
    private val stored = StoredValue(File(root, "voices.json"), ListSerializer(KnownVoice.serializer()), emptyList())
    val all: StateFlow<List<KnownVoice>> get() = stored.value

    /** From here or from another device. A voice belongs to whoever it was last said to be. */
    fun learn(voices: List<KnownVoice>) {
        val new = voices.filter { it.voiceprint.isNotEmpty() && it.name.isNotBlank() } - all.value.toSet()
        if (new.isNotEmpty()) stored.update { known ->
            val latest = (new + known).sortedByDescending { it.namedAtMs }.distinctBy { it.voiceprint }
            latest.groupBy { it.name.lowercase() }.values.flatMap { same -> same.take(MOST_FOR_ONE).map { it.copy(name = same.first().name) } }.take(MOST)
        }
    }

    fun forget(name: String) = stored.update { known -> known.filterNot { it.name.equals(name, ignoreCase = true) } }

    /** This was not who it was said to be. */
    fun forget(voiceprint: List<Float>) {
        if (all.value.any { it.voiceprint == voiceprint }) stored.update { known -> known.filterNot { it.voiceprint == voiceprint } }
    }

    fun rename(old: String, new: String) = stored.update { known -> known.map { if (it.name.equals(old, ignoreCase = true)) it.copy(name = new) else it } }

    private companion object {
        const val MOST_FOR_ONE = 5
        const val MOST = 200 // all of them are sent along with every recording
    }
}
