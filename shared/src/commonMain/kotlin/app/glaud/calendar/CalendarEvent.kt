package app.glaud.calendar

import app.glaud.data.Folder
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A meeting on its way into a calendar. It takes an hour there, or the whole day as long as nobody said a [time]. People can
 * change all of it in the calendar before they save it.
 */
class CalendarEvent(val title: String, val day: LocalDate?, val time: LocalTime?, val notes: String) {
    /** Opens Google Calendar with everything filled in. */
    fun link(zone: ZoneId = ZoneId.systemDefault()): String {
        val dates = day?.let { if (time == null) "${DAY.format(it)}/${DAY.format(it.plusDays(1))}" else "${TIME.format(it.atTime(time))}/${TIME.format(it.atTime(time).plusHours(1))}" }
        val fields = listOf("action" to "TEMPLATE", "text" to title, "dates" to dates, "ctz" to zone.id, "details" to notes.ifBlank { null })
        return "https://calendar.google.com/calendar/render?" + fields.filter { it.second != null }.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }
    }

    /** For calendar apps on a phone. A whole day belongs to no time zone, and noon in Greenwich is the same day nearly everywhere. */
    fun startMs(zone: ZoneId = ZoneId.systemDefault()): Long? =
        day?.let { (if (time == null) it.atTime(12, 0).atZone(ZoneOffset.UTC) else it.atTime(time).atZone(zone)).toInstant().toEpochMilli() }

    fun endMs(zone: ZoneId = ZoneId.systemDefault()): Long? = startMs(zone)?.let { if (time == null) it else it + 3_600_000 }

    private companion object {
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    }
}

/** What a meeting of the user's group is called, like "Group 3, Biology 101". */
fun Folder.meetingTitle(): String = listOfNotNull(groupLabel, name).joinToString()

/** Like "Fri 4 Sep, 10:00". Null if there is no day yet. */
val Appointment.whenText: String?
    get() = day?.let { DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH).format(it) + time?.let { at -> ", $at" }.orEmpty() }
