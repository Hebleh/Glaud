package app.glaud.calendar

import app.glaud.data.Transcript
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.abs

/**
 * A meeting that came up in a recording, at [atMs]. The [day] or the [time] is null if nobody said it, or if somebody was
 * against it. Only if it is [agreed] did somebody clearly say yes, and nobody no after that.
 */
data class Appointment(val atMs: Long, val day: LocalDate?, val time: LocalTime?, val agreed: Boolean)

/**
 * Finds the meetings that people arrange in a [transcript]. It goes by the words that are usual for that in English, so it
 * is quick, needs no model, and never makes up a date. What it misses is not lost, because it is in the transcript.
 *
 * It reads one clause after the other. A plan starts with "we should meet" or "how about Friday?". Only days and times that
 * are said like a suggestion fill it in, so "my shift starts at three" does not. Then it matters who says yes or no, and
 * the last word counts. [classes] are the times of the class itself, which is no other meeting.
 */
fun findAppointments(transcript: Transcript, startedAt: LocalDateTime, classes: List<LocalDateTime> = emptyList()): List<Appointment> {
    val plans = ArrayList<Plan>()
    var plan: Plan? = null
    for (clause in clausesOf(transcript)) {
        if (plan != null && clause.atMs - plan.lastMs > FORGOTTEN_MS) plan = null
        val said = readDates(clause.text, startedAt.plus(Duration.ofMillis(clause.atMs)).toLocalDate(), plan?.isMorning, mayBeBare = plan?.isOnTopic == true)
        val isInvitation = clause.namesMeeting && (clause.isAbout(INVITES) || said.moments.isNotEmpty())
        val suggests = said.moments.isNotEmpty() && SUGGESTED.containsMatchIn(said.shape)
        if (plan == null) {
            plan = plans.lastOrNull()?.takeIf { suggests && clause.isAbout(CHANGES) }
                ?: if (isInvitation || suggests || clause.isAbout(STARTS)) Plan(clause).also { plans += it } else continue
        } else if (isInvitation && if (plan.agreed != null) clause.isAbout(ANOTHER) else !plan.isMeeting && said.moments.isNotEmpty()) {
            plan = Plan(clause).also { plans += it }
        }
        plan.hear(clause, said, suggests)
    }

    fun isClass(day: LocalDate, time: LocalTime?) = classes.any { it.dayOfWeek == day.dayOfWeek && (time == null || abs(Duration.between(it.toLocalTime(), time).toMinutes()) <= 45) }
    val found = plans.mapNotNull { it.result()?.withDay(startedAt) }.filter { it.day == null || !it.day.atTime(it.time ?: LocalTime.MAX).isBefore(startedAt) && !isClass(it.day, it.time) }
    val agreed = ArrayList<Appointment>()
    // "See you on Friday" means the same meeting as "Friday at 10" before it.
    for (one in found) if (one.agreed && agreed.none { Moment(it.day, it.time).fits(Moment(one.day, one.time)) }) agreed += one
    // What stayed open only matters if nothing was agreed on afterwards.
    return agreed + listOfNotNull(found.lastOrNull()?.takeIf { !it.agreed })
}

/** "See you at three" most likely means today, but nobody said so. */
private fun Appointment.withDay(startedAt: LocalDateTime): Appointment {
    if (day != null || time == null) return this
    val saidAt = startedAt.plus(Duration.ofMillis(atMs))
    return if (saidAt.toLocalTime() < time) copy(day = saidAt.toLocalDate()) else copy(time = null)
}

/** After this long without a word about a plan, people talk about something else. */
private const val FORGOTTEN_MS = 90_000L

/** A yes or no can only be an answer for so long. */
private const val ANSWER_MS = 30_000L

private class Clause(val atMs: Long, val segment: Int, val speaker: Int?, val text: String) {
    val isQuestion = text.endsWith("?")
    fun isAbout(words: Regex) = words.containsMatchIn(text)
    val namesMeeting = isAbout(MEETS) && !isAbout(OTHER_MEETING)
}

private fun clausesOf(transcript: Transcript): List<Clause> = transcript.segments.flatMapIndexed { index, segment ->
    val text = segment.text.lowercase().replace('’', '\'').replace(SHORT_FORM, "$1m").replace("let us ", "let's ")
    var from = 0
    text.split(CLAUSE_END).map { part ->
        val at = text.indexOf(part, from).also { from = it + part.length }
        Clause(segment.startMs + (segment.endMs - segment.startMs) * at / text.length.coerceAtLeast(1), index, segment.speaker, part.trim())
    }.filter { it.text.isNotEmpty() }
}

/** What people have said so far about one meeting. */
private class Plan(start: Clause) {
    private val atMs = start.atMs
    private val speakers = HashSet<Int?>()
    private val options = ArrayList<Moment>()

    /** What the next suggestion completes: after "Friday at three", "or Saturday" is at three as well. */
    private var context = Moment()

    /** What a yes would be about. */
    private var current: Moment? = null
    private var suggestion = start
    private var against: Clause? = null
    private var isUndecided = false
    private var agreedIn = -1
    private var agreedAtMs = atMs
    var agreed: Moment? = null
        private set

    /** Whether somebody invited the others, and did not only talk about some meeting. */
    var isMeeting = false
        private set

    private var namesDay = false

    /** False after a question about something else, which the next yes or no answers. */
    var isOnTopic = true
        private set
    var isMorning: Boolean? = null
        private set
    var lastMs = atMs
        private set

    fun hear(clause: Clause, said: SpokenDates, suggests: Boolean) {
        val agrees = clause.isAbout(AGREES)
        val invites = clause.isAbout(INVITES) || clause.isQuestion && said.moments.isNotEmpty()
        isMeeting = isMeeting || agrees || clause.isAbout(STARTS) || clause.namesMeeting && invites
        namesDay = namesDay || said.moments.any { it.day != null }
        val isAnswer = clause.atMs - lastMs <= ANSWER_MS
        val isByOther = clause.speaker == null || clause.speaker != suggestion.speaker
        val isRefusal = said.moments.isNotEmpty() && REFUSED.containsMatchIn(said.shape)
        if (!isRefusal) said.isMorning?.let { isMorning = it }
        when {
            isRefusal -> for (moment in said.moments) refuse(moment, said.isMorning)
            said.moments.isNotEmpty() && (suggests || clause.namesMeeting) -> suggest(clause, said, agrees)
            clause.namesMeeting -> Unit
            said.moments.isNotEmpty() || !isAnswer || clause.isQuestion && !clause.isAbout(CHECKS) -> {
                if (clause.isQuestion) isOnTopic = false
                return
            }
            agrees && clause.segment != suggestion.segment -> if (isFineWith(clause)) agree(clause)
            !isOnTopic -> return
            clause.isAbout(CANNOT) || clause.isAbout(UNSURE) || agreed == null && (clause.isAbout(NO) && isByOther || clause.isAbout(LATER)) -> {
                if (current == agreed) agreed = null
                against = clause
                isUndecided = true
            }
            clause.isAbout(YES) -> if (isByOther && against == null) agree(clause)
            else -> return
        }
        isOnTopic = true
        speakers += clause.speaker
        lastMs = clause.atMs
    }

    /** Whoever was against it, or not sure, has to say yes themselves. */
    private fun isFineWith(clause: Clause) = against.let { it == null || it.speaker == clause.speaker }

    private fun agree(clause: Clause) {
        agreed = current ?: return
        agreedIn = clause.segment
        agreedAtMs = suggestion.atMs
        against = null
    }

    private fun refuse(moment: Moment, inMorning: Boolean?) {
        isUndecided = true
        if (moment.time == null && inMorning != null && inMorning != isMorning) return // the other half of that day may do
        options.removeAll(moment::isPartOf)
        if (agreed?.let(moment::isPartOf) == true) agreed = null
        if (!moment.isPartOf(context)) return
        current = null
        context = Moment(context.day.takeIf { moment.day == null }, context.time.takeIf { moment.time == null })
    }

    private fun suggest(clause: Clause, said: SpokenDates, agrees: Boolean) {
        val before = current
        val new = said.moments.map { moment ->
            fun isThen(time: LocalTime?) = time == null || said.isMorning == null || said.isMorning == time.hour < 12
            (options.lastOrNull { moment.fits(it) && isThen(it.time) } ?: Moment(context.day, context.time?.takeIf(::isThen))) + moment
        }
        val isNew = new.any { it !in options }
        options += new.filter { it !in options }
        context = Moment(new[0].day.takeIf { day -> new.all { it.day == day } }, new[0].time.takeIf { time -> new.all { it.time == time } })
        current = context.takeIf { new.size == 1 }
        if (current != before) against = null
        val isOwn = clause.segment == suggestion.segment
        val isFull = said.moments.all { it.time != null || new[0].time == null } && !isNew
        if (isNew && agreedIn == clause.segment) agreed = null // "Okay, but how about Saturday?"
        val settles = when {
            clause.isQuestion || current == null -> false
            clause.isAbout(SEE_YOU) -> !isNew || said.moments[0].time != null && said.moments[0].day != null
            isNew || isOwn -> false
            else -> clause.isAbout(SETTLES) || isFineWith(clause) && (agrees || clause.isAbout(BEGINS_WITH_YES) || isFull && clause.speaker != suggestion.speaker)
        }
        if (isNew) suggestion = clause
        if (settles) agree(clause)
    }

    /** Null if this was not about a meeting after all. */
    fun result(): Appointment? {
        if (!isMeeting) return null
        agreed?.let { if (it.day != null || !namesDay) return Appointment(agreedAtMs, it.day, it.time, agreed = it.day != null) }
        val isRefused = against?.let { it.isAbout(CANNOT) || it.isAbout(NO) } == true
        val open = current?.takeIf { it.day != null && !isRefused }
        val isAnnounced = open?.time != null // by one person, such as a professor
        if (!isAnnounced && (speakers.size < 2 || options.isEmpty() && !isUndecided)) return null
        return Appointment(if (open == null) atMs else suggestion.atMs, open?.day, open?.time, agreed = false)
    }
}

private val SHORT_FORM = Regex("""\b([ap])\.\s?m\b\.?""") // p.m.

/** The end of a sentence, or a comma before a new subject: "Friday is fine, | I can bring the laptop, | but not the charger". */
private val CLAUSE_END = Regex(
    """(?<=[.?!;])\s+|,?\s+(?=but\b)|,\s+(?=(?:(?:so|and|then|because|since|or|if|when|as) )?(?:i|i'm|i'll|i've|i'd|we|we're|we'll|you|he|she|it|it's|they|that|that's|this|there|my|our|your|let's|let|""" +
        """what|who|how|where|why|can|could|should|does|is|are|works|sounds|see|the(?! \d))\b)""",
)
private const val TAIL = """[.!?, ]*$"""

private val MEETS = Regex(
    """\bmeet(?:ing|ings|up)?\b(?! (?:(?:these|those|their|its|our)\b|(?:the|this|all) (?!day|next|week|coming|\d|\w+day\b|morning|afternoon|evening)))|\b(?:get|come|sit) together\b|\bcatch up\b|\bcall each other\b|""" +
        """\b(?:a|the|our|another|video|phone|group|zoom|quick|short) call\b|\b(?:on|over|via|a) (?:zoom|teams|discord|facetime|skype)\b|\brehears|\bpracti[cs]e together\b|""" +
        """\b(?:study|review|work|working|group|practice|planning) session\b""",
)

/** Somebody's meeting with others, or one that is over. */
private val OTHER_MEETING = Regex(
    """\bmy (?:\w+ ){0,2}meeting|\bi(?:'ve got| have| got) (?:a|an|another) (?:\w+ ){0,2}meeting|\bthey (?:\w+ ){0,2}meet|\b(?:was|were)\b(?! (?:thinking|wondering))|\b(?:did|had|happened|occurred|took place|held|remember)\b""",
)
private val INVITES = Regex("""\b(?:we|us|let's|lets|you|everyone|everybody|(?:next|our|another) (?:meeting|call|rehearsal))\b""")

/** Starts a plan without a word for the meeting itself. */
private val STARTS = Regex(
    """\b(?:are|is) (?:you|everyone|everybody|anyone|anybody)(?: guys| all| both| two)? (?:still )?(?:free|available|around)\b|\bwhen (?:are|is) (?:you|we|everyone|everybody)(?: guys| all)? (?:free|available)\b|""" +
        """\bwhat (?:time|day) (?:works|suits|is good)\b|\b(?:does|would) .{0,30}\bwork for (?:you|everyone|everybody|all)\b|\bdo (?:you|we|any of you)(?: guys| all| both)? have (?:any |some )?time\b""",
)
private val CHANGES = Regex("""\b(?:instead|make it|move (?:it|the)|change (?:it|the)|push (?:it|the)|postpone|reschedule)\b""")
private val ANOTHER = Regex("""\b(?:also|another|again|second|as well)\b|^and\b""")

/** How people put a day or a time that they suggest. An @ stands for it. */
private val SUGGESTED = run {
    val people = "(?:we|you|i|everyone|everybody|anyone)(?: all| both| guys)?"
    val verbs = "(?: only| also| still| even| maybe| probably| all| just| do| doing| say| make| take| try| go| aim| stick| lock| keep| plan| set| have| schedule| move| change| push| shift| start| join| come| over| be| there| meet| prefer| suggest| rather| settle| it| that| this| with| to| in| on| back)*"
    val good = "(?:free|available|open|have time|have some time|possible|fine|good|great|better|best|okay|ok|perfect|works?|suits?|fits?)"
    val yes = "ok|okay|yes|yeah|yep|ya|no|nah|well|so|then|and|or|but|hmm|um|uh|oh|ah|maybe|perhaps|rather|better|actually|alright|all right|perfect|great|good|cool|sure|awesome|nice|fine|right|sorry|also|even|only|just|guys|la|lah|lor|leh|wei|eh"
    Regex(
        listOf(
            """^(?:(?:$yes)[, ]+)*@(?=$|[?.!,]| (?:then|instead|too|also|it is|would|could|should|might|can|works?|sounds|seems|looks|suits|fits|in|at|on|via|over|online|or|for|with|if|right|sharp|again|maybe|after|before|and|$good)\b""" +
                """| is (?!the\b|my\b|our\b|an?\b|due\b|not\b)| (?:i|we) (?:can|could)(?: do| make)?(?: it| that)?(?: too| then)?$TAIL| i'm (?:\w+ )?free\b)""",
            """,(?: \w+)? @$TAIL""",
            """\b(?:how|what) about (?:\w+ ){0,3}@""",
            """\blet's$verbs @""",
            """\b(?:can|could|shall|should) $people$verbs @""",
            """\b(?:i|we)(?:'d| can| could| would| should| will|'ll)$verbs @""",
            """\bi (?:prefer|suggest|vote|propose|say|think|guess) @""",
            """\b$good(?: for (?:me|us|you|everyone|everybody|all))?(?: only| also| too| again| all day)* @""",
            """\b(?:make|move|change|push|shift|switch|reschedule|postpone)(?: it| that| this| the \w+| our \w+| back| to)* @""",
            """\b(?:does|do|will|would|is|are|could|can) @(?: \w+){0,3} (?:be|work|suit|fit|too|$good)\b|^can @""",
            """\bsee (?:you|ya|everyone)(?: \w+){0,2} @""",
            """\bit(?:'s| is|'ll be| will be| would be| has to be| should be| must be| could be)(?: \w+)? @""",
            """\b(?:we|you) (?:said|agreed|settled|decided|say)(?: on)? @""",
        ).joinToString("|"),
    )
}

/** How people turn a day or a time down. */
private val REFUSED = Regex(
    listOf(
        """@(?: \w+){0,2}? (?:does|do|did|will|would|is|are)(?:n't| not)\b""",
        """(?<!why )\b(?:can't|cannot|can not|couldn't|won't)(?: really| actually| do| make| it| meet| come| be there| work| either| both)* @""",
        """@ (?:i |we )?(?:really |just |definitely |also )?(?:can't|cannot|can not|won't)(?: really| make| it| do| that| come| meet| work| be there| either)*$TAIL""",
        """(?<!why )\bnot(?: \w+)? @|@ (?:also )?(?:not? (?:good|okay|ok|possible|work|free)|no|cannot)\b|\b(?:don't think|doubt|not sure)\b.* @""",
        """\b(?:i'm|i am|i'll be|we're)(?: \w+)? (?:busy|away|out|gone|booked|working|swamped|abroad|travell?ing|at work)(?: \w+){0,2} @|@ (?:i'm|i am|i'll be)(?: \w+)? (?:busy|away|out|gone|booked|working|swamped|abroad|at work)\b""",
        """@ (?:(?:is|are|would be|sounds|seems)(?: \w+){0,3}? |(?:a bit |very |quite |also )?(?:too )?)(?:early|late|impossible|bad|difficult|hard|tough|out|full|packed|tricky|risky|busy|busiest|tight)\b""",
        """\bi(?:'ve got| have got| have| got) (?:a |an |my |another |two |three )?(?:\w+ )?(?:shift|class|classes|lecture|exam|test|practice|training|work|appointment|plans|tutorial|lab|flight|match|game|dinner|party|interview|seminar|meeting) @""",
        """\binstead of @""",
    ).joinToString("|"),
)

/** A yes that hardly means anything but a meeting. */
private val AGREES = Regex(
    """\b(?:works?|fits|suits)(?: \w+)? (?:for|with) (?:me|us|everyone|everybody|all)\b|(?:^|\b(?:that|it|which|time|day|also|still) )works(?: too| fine| great| well| perfectly| totally| also| then)*$TAIL|""" +
        """\b(?:fine|good|great|ok|okay|perfect|better|best|doable) (?:for|with|by) (?:me|us|everyone|everybody)\b|\bsuits (?:me|us)\b|\bsee you(?: all| guys| both| two| everyone| online)* (?:then|there)\b|""" +
        """\bi(?:'m| am|'ll be| will be)(?: \w+){0,2} (?:free|there|available)(?: too| then| as well| at that time| that day)*$TAIL|\b(?:i|we) can (?:make it|make that|do that|be there|come)(?: too| then| as well)*$TAIL""",
)

/** Says yes, but maybe to something else. The whole clause has to be made of it. */
private const val YES_WORDS = """(?:yes|yeah|yep|yup|ya|sure|ok|okay|okie|alright|all right|perfect|great|good|cool|fine|nice|awesome|right|exactly|absolutely|definitely|of course|for sure|no problem|deal|agreed|done|settled|can|lah?|lor|leh|""" +
    """sounds (?:\w+ )?(?:good|great|fine|perfect|solid|nice|ok|okay|like a (?:\w+ )?plan)|let's (?:do|go with|go for|take|lock) (?:that|it)(?: in)?|i can|me too|same here|i'm in|count me in|why not|works|it is|""" +
    """(?:that|it)(?:'s| is) (?:\w+ )?(?:fine|good|great|perfect|okay|ok|cool|doable|a (?:deal|date|plan))|(?:good|great|perfect|solid) (?:idea|plan)|then|too|also|guys|everyone)"""
private val YES = Regex("""^(?:$YES_WORDS[,.! ]*)+$""")
private val BEGINS_WITH_YES = Regex("""^$YES_WORDS\b""")

/** Turns what was suggested into the plan. */
private val SETTLES = Regex("""\bthen\b|\bit is\b|\blet's\b|\bwe(?:'ll| will|'re| are) (?:do|meet|meeting|say|take)\b|\b(?:settled|confirmed)\b""")
private val SEE_YOU = Regex("""\bsee you\b""")

/** Somebody has no time. */
private val CANNOT = Regex(
    """\b(?:can't|cannot|can not|won't)(?: really| actually| make| do| come| meet| be| there| it| that| then| either| at all| in the (?:morning|afternoon|evening)| unfortunately| sorry)*$TAIL|""" +
        """(?:n't| not) (?:\w+ )?(?:work|good|possible) (?:for|with) (?:me|us)\b|\bnot (?:free|available)\b|\b(?:i'm|i am|i'll be)(?: (?!not )\w+)? (?:busy|away|booked|swamped|at work|out of town)\b|""" +
        """n't be able to (?:make|come|meet|join|be)\b|\b(?:postpone|reschedule|cancel|call it off)\b""",
)

/** Somebody has to find out first. */
private val UNSURE = Regex(
    """\bnot sure(?: yet| if (?:i|we) can.*| about that)?$TAIL|\bmight not\b|\b(?:let me|i'll|i'd|i will|i have to|i need to|i should|have to|need to) (?:first |just |quickly )?(?:double[- ])?(?:check|ask|see if|see whether)\b(?=$TAIL|.* (?:my|with|if|whether|first|schedule|calendar|roster|timetable)\b)""",
)
private val NO = Regex("""^(?:(?:well|hmm|oh|ah|um|uh)[,.! ]+)*(?:(?:no|nope|nah|sorry)[,.! ]*)+$|\b(?:that|it|this|neither|time)(?: \w+)? (?:does|do|will|would|is)(?:n't| not) (?:work|good|possible)\b|\bwon't work\b|\btoo (?:early|late|soon|tight)\b""")

/** They put it off. */
private val LATER = Regex(
    """^(?:\w+[, ]+)?(?:maybe|perhaps)(?:[.!?,]|$)|\bwe(?:'ll| will) see\b|\blet's see (?:how|if|when|first)\b|\b(?:group )?chat\b|\bpoll\b|\blet (?:you|me|us|everyone|everybody|them) know\b|\bget back to (?:you|me|us)\b|\b(?:it|that) depends\b|""" +
        """\bkeep .{0,12}\b(?:posted|looking)\b|\btext (?:you|me|us)\b|\b(?:decide|discuss|figure|settle|sort|talk about|agree on|plan)\b.{0,30}\b(?:later|another time|next time)\b|\b(?:later|another time|not yet|no idea)$TAIL|\bi doubt\b""",
)

/** Questions that ask for a yes to what was suggested. */
private val CHECKS = Regex(
    """^(?:\S+ )?\S+$|\b(?:is|does|would|will|sounds?) (?:that|it|this)\b.*\b(?:ok|okay|fine|work|good|possible|suit)|\bwhat do you (?:all |guys )?think\b|\b(?:how|what) about (?:you|the others|everyone)\b|\b(?:what time|which day|which time)\b|\bcan (?:you|everyone|everybody|we all) (?:make|do) (?:it|that)\b""",
)
