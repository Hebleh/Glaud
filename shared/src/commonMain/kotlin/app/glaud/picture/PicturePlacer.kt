package app.glaud.picture

import app.glaud.audio.Player
import app.glaud.data.Recording
import app.glaud.data.distanceTo
import app.glaud.data.formatTimestamp
import app.glaud.data.positionOf
import app.glaud.data.wasRunningAt
import app.glaud.recording.Recorder
import app.glaud.store.Library
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A picture on its way into a recording. [fileTimeMs] is when its file was made, if anyone knows. */
class NewPicture(val name: String, val fileTimeMs: Long?, val content: ByteArray, val onSaved: () -> Unit = {})

/** Finds the recording that was running when a picture was taken, and the moment in it. */
class PicturePlacer(private val library: Library, private val recorder: Recorder, private val player: Player) {
    /** What to tell people, and the recording that got a picture last. */
    class Result(val message: String, val recordingId: String?)

    /** [fits] is false if the picture was taken at another time, or nobody knows when. [isNew] is false if it was there already. */
    internal class Place(val recording: Recording, val atMs: Long, val fits: Boolean, val isNew: Boolean = true)

    /** Takes a while, so not for the main thread. Reads one after the other. [open] is the recording on the screen. */
    @Synchronized
    fun add(pictures: List<() -> NewPicture>, open: String?): Result {
        val placed = ArrayList<Place>()
        val problems = ArrayList<String>()
        for (picture in pictures) {
            try {
                placed += add(picture(), open)
            } catch (e: Refused) {
                problems += e.message!!
            } catch (e: IOException) {
                problems += "Could not save that picture: ${e.message}"
            } catch (_: Throwable) { // such as one that is too large for the memory, which must not harm the recording
                problems += "That picture could not be read."
            }
        }
        return Result((listOfNotNull(describe(placed)) + summarize(problems)).joinToString(" "), placed.lastOrNull()?.recording?.id)
    }

    private class Refused(message: String) : Exception(message)

    private fun add(picture: NewPicture, open: String?): Place {
        val takenAt = timeOfPicture(picture.content, picture.name) ?: picture.fileTimeMs
        val place = placeFor(takenAt, open) ?: throw Refused(
            if (takenAt == null) "Nothing says when that picture was taken. Open the recording it belongs to, then add it again."
            else "Nothing was being recorded on ${dateOf(takenAt)}, when that picture was taken. Open the recording it belongs to, then add it again.",
        )
        val ready = preparePicture(picture.content) ?: throw Refused("That is not a picture that Glaud can read.")
        if (library.root.usableSpace < KEEP_FREE) throw Refused("The storage is almost full, and recordings need the rest.")
        val known = library.get(place.recording.id)?.pictures.orEmpty()
        val added = library.addPicture(place.recording.id, ready.content, ready.extension, place.atMs, takenAt)
        picture.onSaved()
        return Place(place.recording, added.atMs, place.fits, isNew = added !in known)
    }

    /**
     * The running recording comes first, then the one on the screen, then whichever was running at that time. One that was
     * paused then only gets it if no other was running. If there is none at all, the picture still goes into one of the first
     * two, or into one that only just missed it.
     */
    internal fun placeFor(timeMs: Long?, open: String?): Place? {
        val live = recorder.live.value
        val running = live?.let { library.get(it.id) }
        val shown = open?.let(library::get)?.takeIf { it.id != running?.id }
        val others = listOfNotNull(shown) + library.items.value.map { it.recording }.filter { it.id != running?.id && it.durationMs != null }
        val nearest = if (timeMs == null) null else others.minWithOrNull(compareBy({ it.distanceTo(timeMs) }, { !it.wasRunningAt(timeMs) }))
        if (running != null && timeMs != null && running.distanceTo(timeMs, Long.MAX_VALUE) == 0L && (running.wasRunningAt(timeMs) || nearest?.wasRunningAt(timeMs) != true)) {
            return Place(running, running.positionOf(timeMs, live.elapsedMs), fits = true)
        }
        fun Recording.at(timeMs: Long) = Place(this, positionOf(timeMs), fits = distanceTo(timeMs) == 0L)
        return when {
            nearest != null && nearest.distanceTo(timeMs!!) == 0L -> nearest.at(timeMs)
            running != null -> Place(running, live.elapsedMs, fits = timeMs == null) // nothing better to go by than now
            shown != null -> if (timeMs != null) shown.at(timeMs) else Place(shown, playingAt(shown) ?: 0, fits = playingAt(shown) != null)
            nearest != null && nearest.distanceTo(timeMs!!) < JUST_MISSED_MS -> nearest.at(timeMs)
            else -> null
        }
    }

    private fun playingAt(recording: Recording) = player.state.value?.takeIf { it.recordingId == recording.id }?.positionMs

    private fun describe(all: List<Place>): String? {
        val places = all.filter { it.isNew }
        val twice = all.size - places.size
        return listOfNotNull(
            describeNew(places),
            when {
                twice == 0 -> null
                all.size == 1 -> "That picture is in ${all.single().recording.title} already, at ${formatTimestamp(all.single().atMs)}."
                twice == 1 -> "One of the pictures was there already."
                else -> "$twice of the pictures were there already."
            },
        ).joinToString(" ").ifEmpty { null }
    }

    private fun describeNew(places: List<Place>): String? {
        val last = places.lastOrNull() ?: return null
        val unsure = places.count { !it.fits }
        val names = places.map { it.recording.title }.distinct()
        val where = if (names.size == 1) names.single() else "${names.size} recordings"
        if (places.size > 1) return "Added ${places.size} pictures to $where." + if (unsure == 0) "" else " Check the place of $unsure of them. Nothing was being recorded when they were taken, or nobody knows when that was."
        return "Added to $where at ${formatTimestamp(last.atMs)}." + if (unsure == 0) "" else " That is a guess, so tap the picture to move it."
    }

    private fun summarize(problems: List<String>): List<String> =
        if (problems.size > 1) listOf("${problems.size} pictures were left out.", problems.first()) else problems

    private fun dateOf(ms: Long) = DateTimeFormatter.ofPattern("d MMM 'at' HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

    private companion object {
        const val JUST_MISSED_MS = 15 * 60_000L
        /** Enough for more than six hours of sound. */
        const val KEEP_FREE = 100L shl 20
    }
}
