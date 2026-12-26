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

/** A stretch that was not recorded: the app was killed, something else had the microphone, or the recording was stopped and then continued. */
@Serializable
data class Gap(val atMs: Long, val lostMs: Long)

@Serializable
data class Recording(
    val id: String,
    val title: String,
    val kind: RecordingKind,
    val createdAtMs: Long,
    /** Null while recording, or if the app was killed before the recording was closed. */
    val durationMs: Long? = null,
    val marks: List<Mark> = emptyList(),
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
    /** Names and terms that come up in it, spelled correctly. The transcript is checked for them, and whatever writes a summary gets them. */
    val terms: List<String> = emptyList(),
    /** The [details] that the paired computer has, or null if it does not have this recording. */
    val sentDetails: Int? = null,
) {
    /** The [gaps] that are long enough to mention. */
    val missing: List<Gap> get() = gaps.filter { it.lostMs >= 1_000 }

    /** What the user wrote, each with its moment. All other [marks] are stars. */
    val notes: List<Mark> get() = marks.filter { it.note.isNotBlank() }

    /** Stands for everything that people can still change once a recording has ended. */
    val details: Int get() = (listOf(title, pictures) + terms + notes).hashCode()

    /** True for as long as it has the name that Glaud gave it. */
    val isUnnamed: Boolean get() = title.endsWith(defaultTitle(kind, Instant.ofEpochMilli(createdAtMs)))

    /** What to call a file that is made from it. Classes tend to have the same name every week. */
    val fileName: String
        get() {
            val short = title.take(60).dropLastWhile(Char::isHighSurrogate).trimEnd() // Windows refuses paths that are too long
            return if (isUnnamed) short else "$short, ${FILE_DATE.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(createdAtMs))}"
        }
}

private val FILE_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** The name Glaud gives a recording before the person names it. */
fun defaultTitle(kind: RecordingKind, at: Instant): String =
    "${kind.label}, ${DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault()).format(at)}"

/** A recording plus what has been produced from it so far. */
data class LibraryItem(val recording: Recording, val hasTranscript: Boolean, val hasSummary: Boolean)
