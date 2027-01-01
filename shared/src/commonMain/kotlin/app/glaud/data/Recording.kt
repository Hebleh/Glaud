package app.glaud.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable

enum class RecordingKind(val label: String) { Class("Class"), Meeting("Meeting"), Note("Voice note") }

/** A moment that the user flagged as important, or a [note] that they wrote about it. */
@Serializable
data class Mark(val atMs: Long, val note: String = "")

/** The user tapped a [name] while that person was talking. */
@Serializable
data class Talking(val atMs: Long, val name: String)

/** A stretch that was not recorded: the app was killed, something else had the microphone, or the recording was stopped and then continued. */
@Serializable
data class Gap(
    val atMs: Long,
    /** [UNKNOWN] between two recordings if nobody knows when one of them was made. */
    val lostMs: Long,
    /** The recording went on meanwhile, but with nothing but silence, because a call or another app had the microphone. */
    val silent: Boolean = false,
) {
    companion object {
        const val UNKNOWN = -1L
    }
}

@Serializable
data class Recording(
    val id: String,
    val title: String,
    val kind: RecordingKind,
    val createdAtMs: Long,
    /** Null while recording, or if the app was killed before the recording was closed. */
    val durationMs: Long? = null,
    val marks: List<Mark> = emptyList(),
    /** Notes that were deleted or changed, so that the paired computer does the same. */
    val removedNotes: List<Mark> = emptyList(),
    val talking: List<Talking> = emptyList(),
    /** Set when this recording should be processed by the paired computer. */
    val sendToComputer: Boolean = false,
    /** Made on another device, which has the original and may still add to it. */
    val received: Boolean = false,
    val error: String? = null,
    val gaps: List<Gap> = emptyList(),
    /** How often its transcript or summary was started without getting any further. Keeps a crash from repeating forever. */
    val attempts: Int = 0,
    /** Why there is no summary from this device. The recording and its transcript are fine. */
    val summaryError: String? = null,
    val deletedAtMs: Long? = null,
    /** What the clock said at the start, and again after every pause and gap. */
    val clock: List<ClockPoint> = emptyList(),
    /** Made by another app, so [createdAtMs] only says when it came here. */
    val imported: Boolean = false,
    /** In the order of the recording. */
    val pictures: List<Picture> = emptyList(),
    /** The files of pictures that were taken out, so that the paired computer does the same. */
    val removedPictures: List<String> = emptyList(),
    /** The folder that it is in, as it is now. */
    val folder: Folder? = null,
    /** The [details] that the paired computer has, or null if it does not have this recording. */
    val sentDetails: Int? = null,
) {
    /** The [gaps] that are long enough to mention. */
    val missing: List<Gap> get() = gaps.filter { it.lostMs >= 1_000 || it.lostMs == Gap.UNKNOWN }

    /** Where the sound does not follow from what was before: after a pause or a gap, and where another recording goes on. */
    val breaks: List<Long> get() = (gaps.map { it.atMs } + clock.map { it.atMs }).distinct()

    /** What the user wrote, each with its moment. All other [marks] are stars. */
    val notes: List<Mark> get() = marks.filter { it.note.isNotBlank() }

    val terms: List<String> get() = folder?.terms.orEmpty()

    /** Whether some of the [terms] are newer than the [transcript], which then was not checked for them. */
    fun hasTermsAfter(transcript: Transcript): Boolean = terms.any { it !in transcript.terms }

    /**
     * Stands for everything about this recording that people can still change once it has ended. Made of text and numbers
     * only, because the hash of anything else can be another one after the next start.
     */
    val details: Int get() = (listOf(title, pictures) + notes + listOfNotNull(folder?.name)).hashCode()

    val createdAt: Instant get() = Instant.ofEpochMilli(createdAtMs)

    /** True for as long as nothing but its time tells it apart. In a folder, it is called like that. */
    val isUnnamed: Boolean get() = title.endsWith(defaultTitle(kind, createdAt))

    /** False if Glaud came up with the name. */
    val isNamed: Boolean get() = !isUnnamed && title != defaultTitle(kind, createdAt, folder)

    /** The same recording in another [folder], or in none. If Glaud came up with its name, that changes too. */
    fun into(folder: Folder?): Recording =
        copy(folder = folder, title = if (isNamed || folder?.name == this.folder?.name) title else defaultTitle(kind, createdAt, folder))

    /** What to call a file that is made from it. Classes tend to have the same name every week. */
    val fileName: String
        get() {
            val short = title.take(60).dropLastWhile(Char::isHighSurrogate).trimEnd() // Windows refuses paths that are too long
            return if (isUnnamed) short else "$short, ${FILE_DATE.withZone(ZoneId.systemDefault()).format(createdAt)}"
        }
}

private val FILE_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** The name Glaud gives a recording before the person names it. */
fun defaultTitle(kind: RecordingKind, at: Instant, folder: Folder? = null): String = when {
    folder == null -> "${kind.label}, ${DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault()).format(at)}"
    kind == RecordingKind.Class -> folder.name
    else -> "${folder.name} ${kind.label.lowercase()}"
}

/** A recording, and when what was made from it so far was last changed. Zero if it does not exist. */
data class LibraryItem(val recording: Recording, val transcriptAtMs: Long, val summaryAtMs: Long) {
    val hasTranscript: Boolean get() = transcriptAtMs > 0
    val hasSummary: Boolean get() = summaryAtMs > 0
}
