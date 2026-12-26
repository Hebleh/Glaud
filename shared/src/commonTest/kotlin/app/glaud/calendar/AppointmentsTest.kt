package app.glaud.calendar

import app.glaud.data.Folder
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Each talk takes place on Tuesday, 1 September 2026, at ten o'clock. One line is what one person says without a break. */
class AppointmentsTest {
    private val start = LocalDateTime.of(2026, 9, 1, 10, 0)

    private fun talk(text: String): Transcript {
        val names = ArrayList<String>()
        val segments = text.trimIndent().lines().filter { it.isNotBlank() }.mapIndexed { index, line ->
            val name = line.substringBefore(": ")
            if (name !in names) names += name
            Segment(index * 6_000L, index * 6_000L + 5_500, line.substringAfter(": "), names.indexOf(name))
        }
        return Transcript(segments, names.indices.map { Speaker(it) })
    }

    /** Like "yes 2026-09-04 10:00", "open" or "open 2026-09-04 10:00". */
    private fun found(text: String, vararg classes: LocalDateTime) = findAppointments(talk(text), start, classes.toList())
        .map { listOfNotNull(if (it.agreed) "yes" else "open", it.day, it.time).joinToString(" ") }

    private fun check(vararg expected: String, text: String) = assertEquals(expected.toList(), found(text), text.trimIndent())

    @Test
    fun aSuggestionNeedsAYes() {
        check("yes 2026-09-04 10:00", text = """
            A: We should meet once more before the presentation. How about Friday at 10?
            B: Works for me.
        """)
        check("open 2026-09-04 10:00", text = """
            A: We should meet once more before the presentation. How about Friday at 10?
            B: So who writes the introduction?
        """)
        check("open", text = """
            A: Can we meet on Friday at 10?
            B: Sorry, I can't.
        """)
        check("open", text = """
            A: We should meet again before the presentation.
            B: Yes, let's decide that later in the group chat.
        """)
    }

    @Test
    fun theLastWordCounts() {
        check("yes 2026-09-04 10:00", "open", text = """
            Me: Great. We should also meet once to put everything together before the poster session.
            B: Yes, how about Thursday at 3, in the library?
            C: Thursday does not work for me, I have a shift until 6.
            A: What about Friday morning then, at 10?
            B: Friday at ten is fine for me.
            C: Works for me too.
            Me: Good. Then Friday at 10, in the library. I will book a room on the second floor.
            A: Perfect. And who prints the poster? The print shop needs two days.
            B: I am not sure yet. Let us decide that on Friday, when we have seen all of it.
            Me: One more thing. Professor Lee wants a draft of the abstract. Ana, can you send it to me tonight?
            A: Yes, I will send it tonight.
            C: Should we also meet after the poster session to write the report?
            B: Maybe, let us see how it goes first.
        """)
        check("yes 2026-09-05 11:00", text = """
            A: Let's meet on Friday at 10.
            B: Okay.
            C: Friday cannot. Saturday can.
            A: Saturday at 11?
            C: Can.
        """)
        check("yes 2026-09-04 11:00", text = """
            A: Shall we meet on Friday at 10?
            B: Sounds good.
            A: Actually, can we make it eleven?
            B: Sure.
        """)
        check("open 2026-09-03 16:00", text = """
            A: Let's have a call on Thursday at 4.
            B: Works for me.
            C: Not sure, I have to check my shifts first.
        """)
    }

    @Test
    fun thingsToDoAreNoMeetings() {
        check(text = """
            A: Did you finish the graphs?
            B: Not yet. My shift starts at three, so I will do them on Friday.
            A: Works for me. Send them to me by Friday at 5.
            B: Okay. See you.
        """)
        check("yes 2026-09-04 10:00", text = """
            A: Let's meet on Friday at 10.
            B: Works for me.
            A: Great. Could you do the graphs tomorrow?
            B: Maybe. I have to check with my boss first.
            A: The exam is on Monday at 9, so we should finish it on Sunday.
            B: I can't open that file.
        """)
        check(text = """
            A: The two trains meet at 3, and you can see that on the board.
            B: Is that right?
            A: Yes. The next exam is on Friday at 10.
        """)
        check(text = """
            A: So they would meet at 2 pm, and again at 5 pm?
            B: Yes, exactly.
        """)
        check(text = """
            A: In 1919 there was a meeting at 10 on Monday.
            B: Was the meeting in Paris?
            A: Yes, right.
        """)
    }

    @Test
    fun onePersonAloneAgreesToNothing() {
        check("open 2026-09-04 10:00", text = """
            A: We will have a review session on Friday at 10. That works well for me.
        """)
        check("open 2026-09-04 15:00", text = """
            A: Should we meet on Friday at three? Friday is good for me.
            A: Okay. Next question.
            B: What was the answer to number four?
        """)
    }

    @Test
    fun whoeverHadADoubtHasToSayYes() {
        check("yes 2026-09-03 16:00", text = """
            A: Shall we meet on Thursday at 4?
            B: Let me check my calendar.
            A: Sure.
            B: Yes, that works.
        """)
        check("open 2026-09-03 16:00", text = """
            A: Shall we meet on Thursday at 4?
            B: Let me check my calendar.
            C: Works for me.
        """)
        check("open", text = """
            A: Shall we meet on Thursday at 4?
            B: Yes.
            C: I won't be able to make it.
            A: Okay, then we have to reschedule.
        """)
    }

    @Test
    fun aDayAndATimeCanComeOneAfterTheOther() {
        check("yes 2026-09-04 15:30", text = """
            A: When can we meet?
            B: Friday is good for me.
            C: Friday works. What time?
            B: Half past three?
            A: Perfect.
        """)
        check("yes 2026-09-04 19:00", text = """
            A: Are you free on Friday evening?
            B: Yes. At 7?
            A: Seven is fine.
        """)
        check("yes 2026-09-04", text = """
            A: Can we meet on Friday?
            B: Sure.
        """)
        check("yes 2026-09-05 10:00", text = """
            A: Can we meet on Friday at 10?
            B: Friday I can't. Saturday is better.
            A: Okay.
        """)
        check("open", text = """
            A: Can we meet on Friday or Saturday?
            B: Yes, sure.
        """)
    }

    /** Then it is most likely today. But as nobody said that, it does not count as agreed. */
    @Test
    fun aTimeWithoutADayIsOnlyAGuess() {
        check("open 2026-09-01 15:00", text = """
            A: Can we meet at three?
            B: Sure. See you then.
        """)
        check("open", text = """
            A: Can we meet at nine?
            B: Sure. See you then.
        """)
        check("open", text = """
            A: Can we meet on Monday morning?
            B: Monday morning is bad.
            A: At three then?
            B: Okay.
        """)
    }

    @Test
    fun anAgreementHoldsUntilThereIsAnotherOne() {
        check("yes 2026-09-04 10:00", text = """
            A: Friday at 10, then?
            B: Works for me.
            A: Or how about Saturday?
            B: No, sorry.
        """)
        check("yes 2026-09-04 10:00", "yes 2026-09-06 20:00", text = """
            A: Let's meet on Friday at 10.
            B: Okay.
            A: And should we also have a call on Sunday at 8 in the evening?
            B: Yes, good idea.
        """)
        check("yes 2026-09-04 10:00", text = """
            A: Let's meet on Friday at 10.
            B: Okay.
            A: Did you read the paper?
            B: Yes, it is about enzymes.
            A: Good. Then see you on Friday.
        """)
    }

    @Test
    fun understandsHowPeopleTalkInSingapore() {
        check("yes 2026-09-02 14:30", text = """
            A: Eh, tomorrow can meet or not?
            B: Tomorrow morning cannot. Afternoon can.
            C: 2:30 can?
            A: 2:30 can.
            B: Okay lah, tomorrow 2:30.
        """)
    }

    @Test
    fun theClassItselfIsNoOtherMeeting() {
        val text = """
            A: We meet again next Tuesday at 10. Are you free on Thursday at 2 for the review session?
            B: Yes, that works.
        """
        assertEquals(listOf("yes 2026-09-03 14:00"), found(text, start))
        val thursdays = start.plusDays(2)
        val asUsual = "A: So we meet on Thursday at 10.\nB: Okay."
        assertEquals(listOf("yes 2026-09-03 10:00"), found(asUsual, start))
        assertEquals(emptyList(), found(asUsual, start, thursdays))
        assertEquals(emptyList(), found("A: So we meet on Thursday.\nB: Okay.", start, thursdays))
        assertEquals(listOf("yes 2026-09-03 15:00"), found("A: So we meet on Thursday at three.\nB: Okay.", start, thursdays))
    }

    @Test
    fun aMeetingOpensInACalendar() {
        val day = LocalDate.of(2026, 9, 4)
        val zone = ZoneId.of("Asia/Singapore")
        val event = CalendarEvent(Folder("Biology 101", group = "3").meetingTitle(), day, LocalTime.of(10, 0), "Bring the USB stick & snacks")
        assertEquals("Group 3, Biology 101", event.title)
        assertEquals(
            "https://calendar.google.com/calendar/render?action=TEMPLATE&text=Group+3%2C+Biology+101&dates=20260904T100000%2F20260904T110000&ctz=Asia%2FSingapore&details=Bring+the+USB+stick+%26+snacks",
            event.link(zone),
        )
        assertEquals(Instant.parse("2026-09-04T02:00:00Z").toEpochMilli(), event.startMs(zone))
        assertEquals(3_600_000, event.endMs(zone)!! - event.startMs(zone)!!)

        val wholeDay = CalendarEvent("The Catalysts, Biology 101", day, null, "")
        assertContains(wholeDay.link(zone), "&dates=20260904%2F20260905&")
        assertFalse("details" in wholeDay.link(zone))
        for (place in listOf("Asia/Singapore", "Europe/Berlin", "America/Los_Angeles")) assertEquals(day, Instant.ofEpochMilli(wholeDay.startMs()!!).atZone(ZoneId.of(place)).toLocalDate())
        assertFalse("dates" in CalendarEvent("Biology 101", null, null, "").link(zone))
        assertEquals("The Catalysts, Biology 101", Folder("Biology 101", group = "The Catalysts").meetingTitle())
        assertEquals("Biology 101", Folder("Biology 101").meetingTitle())
        assertEquals(listOf("Fri 4 Sep, 10:00", "Fri 4 Sep", null), listOf(day to LocalTime.of(10, 0), day to null, null to null).map { (on, at) -> Appointment(0, on, at, true).whenText })
    }
}
