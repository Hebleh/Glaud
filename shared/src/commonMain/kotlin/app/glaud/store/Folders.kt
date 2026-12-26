package app.glaud.store

import app.glaud.data.Folder
import app.glaud.data.Recording
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer

/**
 * The user's folders, in `folders.json`. Each recording has a copy of its folder, which is always the current one while the
 * app runs. The file of a recording only gets it when something about that recording changes, so it can be an older one.
 */
class Folders(private val library: Library) {
    private val stored = StoredValue(File(library.root, "folders.json"), ListSerializer(Folder.serializer()), emptyList())
    val all: StateFlow<List<Folder>> get() = stored.value

    /** Ignores the case. Null if there is no such folder. */
    fun find(name: String?): Folder? = all.value.find { it.isCalled(name) }

    /**
     * Adds a folder, or changes the one called [instead]. A new one takes in the recordings that are called like it already.
     * Does nothing if another folder has that name.
     */
    @Synchronized
    fun save(folder: Folder, instead: String = folder.name) {
        val old = find(instead)
        val new = folder.copy(name = folder.name.trim(), changedAtMs = System.currentTimeMillis())
        if (new.name.isEmpty() || find(new.name).let { it != null && it != old }) return
        store(new, instead = old)
        if (old?.name == new.name) return library.showFolders()
        for (recording in recordings()) {
            val belongs = if (old != null) old.isCalled(recording.folder?.name) else recording.folder == null && new.isCalled(recording.title)
            if (belongs) library.update(recording.id) { it.into(new) }
        }
    }

    /** Its recordings stay, with the names that they have. */
    @Synchronized
    fun delete(name: String) {
        stored.update { all -> all.filterNot { it.isCalled(name) } }
        for (recording in recordings()) if (recording.folder?.isCalled(name) == true) library.update(recording.id) { it.copy(folder = null) }
    }

    /** From another device, which may know more about the folder, or less. */
    @Synchronized
    fun learn(folder: Folder) {
        val known = find(folder.name)
        store(known?.mergedWith(folder) ?: folder, instead = known)
        library.showFolders()
    }

    /** Takes over the folders that only a recording knows about, for example because it was just restored, or this file is damaged. */
    @Synchronized
    fun adopt() {
        for (folder in recordings().mapNotNull { it.folder }.sortedByDescending { it.changedAtMs }) if (find(folder.name) == null) store(folder)
        library.showFolders()
    }

    private fun recordings(): List<Recording> = library.items.value.map { it.recording }

    private fun store(folder: Folder, instead: Folder? = null) {
        if (folder != instead) stored.update { all -> (all.filterNot { it == instead } + folder).sortedBy { it.name.lowercase() } }
    }
}

/** Folders that this recording could belong to. First those that are usually recorded at this time of the week, then the latest. */
fun suggestFolders(recording: Recording, folders: List<Folder>, all: List<Recording>): List<Folder> {
    fun timeOf(some: Recording): ZonedDateTime = Instant.ofEpochMilli(some.createdAtMs).atZone(ZoneId.systemDefault())
    val time = timeOf(recording)
    fun isSameSlot(other: Recording) = timeOf(other).let { it.dayOfWeek == time.dayOfWeek && abs(it.toLocalTime().toSecondOfDay() - time.toLocalTime().toSecondOfDay()) <= 45 * 60 }
    val others = all.filter { it.id != recording.id }.groupBy { it.folder?.name }
    fun recordingsIn(folder: Folder) = others[folder.name].orEmpty()
    return folders.sortedWith(
        compareByDescending<Folder> { recordingsIn(it).any(::isSameSlot) }.thenByDescending { recordingsIn(it).maxOfOrNull(Recording::createdAtMs) ?: 0L },
    )
}
