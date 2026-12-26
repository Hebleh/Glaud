package app.glaud.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.temporal.TemporalAdjusters

/** A day, a time, or both. */
data class Moment(val day: LocalDate? = null, val time: LocalTime? = null) {
    /** Whether both can mean the same, like "Friday" and "Friday at 10". */
    fun fits(other: Moment) = (day == null || other.day == null || day == other.day) && (time == null || other.time == null || time == other.time)

    /** Whether [other] is this day at this time, as far as this says so. */
    fun isPartOf(other: Moment) = (day == null || day == other.day) && (time == null || time == other.time)

    /** What people mean when they first say this and then [next]. */
    operator fun plus(next: Moment) = Moment(next.day ?: day, next.time ?: time)
}

/**
 * The days and times in something that was said. The [shape] has an @ in their place, so that "how about Friday at three?"
 * and "how about tomorrow?" look the same. [isMorning] is null if the words do not say which half of the day they mean.
 */
internal class SpokenDates(val moments: List<Moment>, val shape: String, val isMorning: Boolean?)

/**
 * Reads the days and times in [text], which is in lower case. [wasMorning] is the half of the day that people were talking
 * about. Only if [mayBeBare] does a number alone count, like the "ten" in "ten is fine".
 */
internal fun readDates(text: String, today: LocalDate, wasMorning: Boolean? = null, mayBeBare: Boolean = false): SpokenDates {
    val saidMorning = HALF_OF_DAY.find(text)?.let { it.value == "morning" }
    if (!ANY.containsMatchIn(text)) return SpokenDates(emptyList(), text, saidMorning) // nearly all of a lecture
    val found = ArrayList<Pair<IntRange, Moment>>()
    fun add(range: IntRange, moment: Moment?) {
        val isMeant = !NOT_THEN.containsMatchIn(text.take(range.first)) && found.none { (other) -> other.first <= range.last && range.first <= other.last }
        if (moment != null && isMeant) found += range to moment
    }

    fun next(dayOfMonth: Int, month: Month? = null) = (0L..366).asSequence().map(today::plusDays).firstOrNull { it.dayOfMonth == dayOfMonth && (month == null || it.month == month) }?.let { Moment(it) }
    fun month(name: String) = Month.entries.first { it.name.lowercase() == name }
    if ("last week" !in text) {
        for (match in MONTH_DAY.findAll(text)) add(match.range, next(match.groupValues[2].toInt(), month(match.groupValues[1])))
        for (match in DAY_MONTH.findAll(text)) add(match.range, next(match.groupValues[1].toInt(), month(match.groupValues[2])))
        for (match in WEEKDAY.findAll(text)) {
            val day = DayOfWeek.valueOf(match.groupValues[2].uppercase())
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val date = when {
                IN_TWO_WEEKS.containsMatchIn(text) -> monday.plusWeeks(2).with(day)
                match.groupValues[1].isNotEmpty() || "next week" in text -> monday.plusWeeks(1).with(day)
                else -> today.with(TemporalAdjusters.next(day))
            }
            add(match.range, match.groupValues[3].toIntOrNull()?.let { next(it) } ?: Moment(date))
        }
        for (match in RELATIVE_DAY.findAll(text)) add(match.range, Moment(today.plusDays(if (match.value.startsWith("the")) 2 else if (match.value == "tomorrow") 1 else 0)))
        for (match in DAY_OF_MONTH.findAll(text)) add(match.range, next(match.groupValues[1].toInt()))
    }

    val isMorning = saidMorning ?: wasMorning.takeIf { found.isEmpty() } // another day starts afresh
    fun addTime(hour: MatchGroup, minute: Int = 0, half: String = "", range: IntRange = hour.range) {
        val number = hour.value.toIntOrNull() ?: (NUMBERS.indexOf(hour.value) + 1)
        if (number !in 1..23) return
        val isLate = half == "pm" || half != "am" && (isMorning == false || number in 1..(if (isMorning == null) 7 else 6) && saidMorning == null)
        val inDay = if (number > 12) number else number % 12 + if (isLate || number == 12 && half != "am") 12 else 0
        add(range, Moment(time = LocalTime.of(inDay, 0).plusMinutes(minute.toLong())))
    }
    for (match in PAST.findAll(text)) addTime(match.groups[2]!!, if (match.groupValues[1] == "half past") 30 else if (match.groupValues[1].endsWith("to")) -15 else 15, range = match.range)
    for (match in EXACT.findAll(text)) addTime(match.groups[1]!!, match.groupValues[2].toInt(), match.groupValues[3], match.range)
    for (match in FULL_HOUR.findAll(text)) addTime(match.groups[1]!!, half = match.groupValues[2], range = match.range)
    for (match in AT_1600.findAll(text)) addTime(match.groups[1]!!, match.groupValues[2].toInt(), range = match.groups[1]!!.range.first..match.range.last)
    for (match in AT_HOUR.findAll(text)) addTime(match.groups[1]!!)
    if (mayBeBare) (BARE_HOUR.find(text) ?: HOUR_ASKED.find(text))?.let { addTime(it.groups[1]!!) }
    if (found.any { it.second.time != null }) for (match in OR_HOUR.findAll(text)) addTime(match.groups[1]!!)
    for (match in NOON.findAll(text)) add(match.range, Moment(time = LocalTime.NOON))

    found.sortBy { it.first.first }
    val moments = ArrayList<Moment>()
    var shape = text
    for ((_, next) in found) {
        val last = moments.lastOrNull()
        when {
            last == null || next.day != null && last.day != null -> moments += next
            next.time != null && last.time != null -> moments += Moment(last.day, next.time)
            else -> moments[moments.lastIndex] = last + next
        }
    }
    for ((range, _) in found.asReversed()) shape = shape.replaceRange(range, "@")
    shape = shape.replace(HALF_AFTER, "@").replace(SEVERAL, "@").replace(BEFORE_IT, "")
    return SpokenDates(moments.distinct(), shape, saidMorning)
}

private val NUMBERS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
private val NUMBER = """(\d{1,2}|${NUMBERS.joinToString("|")})"""
private const val WEEKDAYS = "monday|tuesday|wednesday|thursday|friday|saturday|sunday"
private const val MONTHS = "january|february|march|april|may|june|july|august|september|october|november|december"

/** Without one of these, there is no day and no time. Every month needs a number. */
private val ANY = Regex("""\d|\b(?:$WEEKDAYS|today|tonight|tomorrow|noon|midday|this (?:morning|afternoon|evening)|${NUMBERS.joinToString("|")})\b""")

/** In front of a day or a time that something else is about: "by Friday", "until six". */
private val NOT_THEN = Regex("""\b(by|until|till|before|after|since|last|past|due|than)( on| at)?( the)? $""")
private val WEEKDAY = Regex("""\b(next )?($WEEKDAYS)\b(?:,? the (\d{1,2})(?:st|nd|rd|th))?""")
private val MONTH_DAY = Regex("""\b($MONTHS) (?:the )?(\d{1,2})(?:st|nd|rd|th)?\b(?![:.]\d)""")
private val DAY_MONTH = Regex("""\b(\d{1,2})(?:st|nd|rd|th)? (?:of )?($MONTHS)\b""")
private val RELATIVE_DAY = Regex("""\bthe day after tomorrow\b|\btomorrow\b|\btoday\b|\btonight\b|\bthis (?:morning|afternoon|evening)\b""")
private val IN_TWO_WEEKS = Regex("""\b(?:in two weeks|in 2 weeks|two weeks from|week after next)\b""")

/** What may follow a number that is a day or a time. Another word would be a noun, as in "the 2nd floor" or "at 5 temperatures". */
private const val ENDS = """(?=-?(?:ish)?\s*(?:$|[,.?!;]|(?:on|at|in|then|works?|is|would|or|to|sharp|for|with|after|before|and|instead|too|also|if|because|so|but|via|over|online|""" +
    """can|cannot|can't|could|should|might|does|doesn't|sounds|suits|fits|it|i|i'm|we|the|maybe|until|till|right|again|tomorrow|today|tonight|next|this|$WEEKDAYS)\b))"""
private val DAY_OF_MONTH = Regex("""\bthe (\d{1,2})(?:st|nd|rd|th)$ENDS""")
private val PAST = Regex("""\b(half past|quarter past|quarter to) $NUMBER\b""")
private val EXACT = Regex("""\b(\d{1,2})[:.]([0-5][05])\b(?: ?(am|pm)\b)?""")
private val FULL_HOUR = Regex("""\b$NUMBER ?(am\b|pm\b|o'?clock\b|(?= in the (?:morning|afternoon|evening)))""")
private val AT_1600 = Regex("""\bat (1\d|2[0-3])([0-5]\d)\b""")
private val AT_HOUR = Regex("""\b(?:at|around|about|say|do|make it|from|(?:$WEEKDAYS|tomorrow|today|tonight|morning|afternoon|evening|night),?) $NUMBER$ENDS""")
private val OR_HOUR = Regex("""\b(?:or|and) $NUMBER$ENDS""")
private val BARE_HOUR = Regex("""^(?:(?:ok|okay|yes|yeah|no|well|so|then|and|or|maybe|rather|better|actually|perfect|great)[, ]+)*$NUMBER(?=\s*(?:$|[,.?!]|then\b|it is\b|also\b|can\b|cannot\b|works?\b|(?:is|would be|sounds) (?:\w+ )?(?:fine|good|ok|okay|better|best|perfect|great|possible)\b))""")
private val HOUR_ASKED = Regex("""\b(?:does|is|would) $NUMBER(?= (?:work|be|too|fine|good|ok|okay|better|possible)\b)""")
private val NOON = Regex("""\b(?:noon|midday)\b""")
private val HALF_OF_DAY = Regex("""\b(?:morning|afternoon|evening|tonight|night)\b""")

private val HALF_AFTER = Regex("""@,? (?:in the |at )?(?:early |late )?(?:morning|afternoon|evening|night)\b""")
private val SEVERAL = Regex("""@(?:[, ]+(?:(?:at|on|around|about|or|and|say|maybe|like|the|from) )*@)+""")
private val BEFORE_IT = Regex("""\b(?:(?:on|at|for|around|like|from|this|next|coming|maybe|early|late) )+(?=@)""")
