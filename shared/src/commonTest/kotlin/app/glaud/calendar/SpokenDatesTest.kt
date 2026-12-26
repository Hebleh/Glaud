package app.glaud.calendar

import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** Written the way that the speech model writes it. Said on Tuesday, 1 September 2026. */
class SpokenDatesTest {
    private val today = LocalDate.of(2026, 9, 1)

    private fun read(text: String, wasMorning: Boolean? = null, mayBeBare: Boolean = false) = readDates(text, today, wasMorning, mayBeBare)

    private fun check(text: String, vararg expected: String, wasMorning: Boolean? = null, mayBeBare: Boolean = false) =
        assertEquals(expected.toList(), read(text, wasMorning, mayBeBare).moments.map { listOfNotNull(it.day?.toString()?.drop(5), it.time).joinToString(" ") }, text)

    @Test
    fun readsDays() {
        check("on friday", "09-04")
        check("on tuesday", "09-08") // who means today says so
        check("next thursday", "09-10")
        check("monday next week", "09-07")
        check("in two weeks, on wednesday", "09-16")
        check("tuesday the 14th", "09-14") // the number is more certain than the weekday
        check("the day after tomorrow", "09-03")
        check("how about the 21st?", "09-21")
        check("september the 4th", "09-04")
        check("the 23rd of october", "10-23")
        check("january 15th", "01-15")
        assertEquals(LocalDate.of(2027, 1, 15), read("january 15th").moments.single().day)
        check("thursday or friday", "09-03", "09-04")
    }

    @Test
    fun readsTimes() {
        check("at 3?", "15:00")
        check("at 3.30", "15:30")
        check("around 10.", "10:00")
        check("half past 3", "15:30")
        check("a quarter past 9", "09:15")
        check("a quarter to three", "14:45")
        check("at eleven o'clock", "11:00")
        check("7am", "07:00")
        check("7 pm", "19:00")
        check("at 1600", "16:00")
        check("2 in the afternoon", "14:00")
        check("at 8 in the evening", "20:00")
        check("around noon", "12:00")
        check("from 2 to 4", "14:00")
        check("at three or four", "15:00", "16:00")
        check("at 8", "08:00")
        check("at 8", "20:00", wasMorning = false)
        check("at 4", "16:00", wasMorning = true) // nobody studies at four in the morning
        check("ten is fine", mayBeBare = false)
        check("ten is fine", "10:00", mayBeBare = true)
        check("does 2 work for you?", "14:00", mayBeBare = true)
    }

    @Test
    fun putsDaysAndTimesTogether() {
        check("friday at 3?", "09-04 15:00")
        check("next thursday, 5 pm", "09-10 17:00")
        check("the day after tomorrow at 8 in the evening", "09-03 20:00")
        check("on the 21st at 1600", "09-21 16:00")
        check("half past six on the 30th", "09-30 18:30")
        check("9 pm tonight", "09-01 21:00")
        check("friday at 10 or saturday at 11", "09-04 10:00", "09-05 11:00")
    }

    @Test
    fun leavesOutWhatIsNoDateForAMeeting() {
        for (text in listOf("on the 2nd floor", "at 5 temperatures", "by friday", "until 6", "it closes after 9", "last monday", "before wednesday", "on friday last week", "chapter 7", "a value of 0.05", "we need 3 more")) check(text)
    }

    @Test
    fun theShapeShowsHowItWasSaid() {
        assertEquals("how about @?", read("how about on friday at three?").shape)
        assertEquals("how about @?", read("how about tomorrow?").shape)
        assertEquals("@ works for me", read("thursday evening at 7 works for me").shape)
        assertEquals("then @, in the library", read("then friday at 10, in the library").shape)
        assertEquals("send it by friday", read("send it by friday").shape)
    }

    @Test
    fun aMomentCanBePartOfAnother() {
        val friday = Moment(LocalDate.of(2026, 9, 4))
        val ten = Moment(time = LocalTime.of(10, 0))
        assertEquals(true, friday.fits(ten))
        assertEquals(false, friday.isPartOf(ten))
        assertEquals(true, friday.isPartOf(friday + ten))
        assertEquals(friday + ten, ten + friday)
    }
}
