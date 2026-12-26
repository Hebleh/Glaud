package app.glaud.store

import app.glaud.data.Folder
import app.glaud.data.Recording
import app.glaud.data.attempt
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
    private val stored = StoredValue(File(library.root, "folders.json"), ListSerializer(Folder.serializer()), emptyList()) { all -> all.filter { it.goneTo == null } }
    val all: StateFlow<List<Folder>> get() = stored.value

    /** For the user's other devices, or a folder that was deleted or renamed here would come back from there. */
    val withGone: List<Folder> get() = stored.everything

    /** Ignores the case. Null if there is no such folder. */
    fun find(name: String?): Folder? = all.value.find { it.isCalled(name) }

    /** What has become of a [folder] that something has an older copy of. Null if it was deleted. */
    fun current(folder: Folder?): Folder? {
        var name = folder?.name ?: return null
        repeat(MOST_NAMES) {
            val known = withGone.find { it.isCalled(name) } ?: return if (folder.isCalled(name)) folder else Folder(name)
            name = (known.goneTo ?: return known).ifEmpty { return null }
        }
        return null
    }

    /** A [recording] with its folder as it is now. If that was deleted, it keeps the name that it has. */
    fun upToDate(recording: Recording): Recording = current(recording.folder).let { if (it == null) recording.copy(folder = null) else recording.into(it) }

    /**
     * Adds a folder, or changes the one called [instead]. A new one takes in the recordings that are called like it already.
     * Does nothing if another folder has that name.
     */
    @Synchronized
    fun save(folder: Folder, instead: String = folder.name) {
        val old = find(instead)
        val new = folder.copy(name = folder.name.trim(), changedAtMs = System.currentTimeMillis())
        if (new.name.isEmpty() || find(new.name).let { it != null && it != old }) return
        val gone = old?.takeUnless { it.isCalled(new.name) }?.let { Folder(it.name, changedAtMs = new.changedAtMs, goneTo = new.name) }
        store(listOfNotNull(new, gone))
        if (old != null) return
        for (recording in recordings()) if (recording.folder == null && new.isCalled(recording.title)) library.update(recording.id) { it.into(new) }
    }

    /** Its recordings stay, with the names that they have. */
    @Synchronized
    fun delete(name: String) {
        val folder = find(name) ?: return
        store(listOf(Folder(folder.name, changedAtMs = System.currentTimeMillis(), goneTo = "")))
    }

    /** From another device, which may know more about some of them, or less. */
    @Synchronized
    fun learn(folders: List<Folder>) {
        for (folder in folders) if (folder.name.isNotBlank()) {
            val known = withGone.find { it.isCalled(folder.name) }
            val merged = known?.mergedWith(folder) ?: folder
            if (merged != known) store(listOf(merged))
        }
    }

    /** Takes over the folders that only a recording knows about, for example because it was just restored, or this file is damaged. */
    @Synchronized
    fun adopt() {
        val latest = recordings().mapNotNull { it.folder }.sortedByDescending { it.changedAtMs }.distinctBy { it.name.lowercase() }
        store(latest.filter { folder -> withGone.none { it.isCalled(folder.name) } })
    }

    private fun recordings(): List<Recording> = library.items.value.map { it.recording }

    /** Keeps the [changed] ones instead of what was known about them, and gives every recording its folder as it is now. */
    private fun store(changed: List<Folder>) {
        if (changed.isNotEmpty()) stored.update { all -> (all.filterNot { old -> changed.any { it.isCalled(old.name) } } + changed).sortedBy { it.name.lowercase() } }
        for (recording in recordings()) if (current(recording.folder)?.name != recording.folder?.name) attempt { library.update(recording.id, ::upToDate) }
        library.showFolders()
    }

    private companion object {
        /** Two devices could each rename a folder to what the other one calls it. */
        const val MOST_NAMES = 20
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
