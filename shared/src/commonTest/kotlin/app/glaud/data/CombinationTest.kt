package app.glaud.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Everything in minutes. The phone starts at 9:00, which is minute 0. */
class CombinationTest {
    private val nine = 1_000_000_000_000
    private val Double.min get() = (this * 60_000).toLong()
    private val Int.min get() = this * 60_000L
    private val OVERLAP = 5.0 / 60

    /** Each part is when it began and how long it is. Between two of them, it was paused. */
    private fun recording(id: String, vararg parts: Pair<Double, Double>, title: String = id): Recording {
        val starts = parts.toList().runningFold(0.0) { at, part -> at + part.second }
        return Recording(
            id, title, RecordingKind.Class, nine + parts[0].first.min, starts.last().min,
            clock = parts.zip(starts) { part, at -> ClockPoint(at.min, nine + part.first.min) },
        )
    }

    private fun Combination.parts() = stretches.map { Triple(it.id, it.fromMs / 60_000.0, it.toMs / 60_000.0) }
    private fun Combination.missing() = recording.gaps.map { it.atMs / 60_000.0 to it.lostMs / 60_000.0 }
    private fun assertParts(expected: List<Triple<String, Double, Double>>, actual: Combination) =
        assertEquals(expected.toString(), actual.parts().map { Triple(it.first, it.second, it.third) }.toString())

    @Test
    fun oneGoesOnWhereTheOtherOneStopped() {
        val phone = recording("phone", 0.0 to 30.0, title = "Mitosis").copy(
            marks = listOf(Mark(10.min, "Exam in May"), Mark(20.min)), pictures = listOf(Picture("a.jpg", 5.min)), talking = listOf(Talking(1.min, "Dr. Lee")),
            folder = Folder("Biology"), received = true, sendToComputer = true, attempts = 3, error = "It kept stopping",
        )
        val tablet = recording("tablet", 35.0 to 24.0).copy(marks = listOf(Mark(1.min, "Chapter 7")), pictures = listOf(Picture("b.jpg", 2.min)))
        val both = combinationOf(phone, tablet)
        assertParts(listOf(Triple("phone", 0.0, 30.0), Triple("tablet", 0.0, 24.0)), both)
        assertEquals(listOf(Gap(30.min, 5.min)), both.gaps)
        assertTrue(both.addsSomething)
        assertEquals(
            Recording(
                "", "Mitosis", RecordingKind.Class, nine, 54.min, marks = listOf(Mark(10.min, "Exam in May"), Mark(20.min), Mark(31.min, "Chapter 7")),
                talking = listOf(Talking(1.min, "Dr. Lee")), gaps = listOf(Gap(30.min, 5.min)), clock = listOf(ClockPoint(0, nine), ClockPoint(30.min, nine + 35.min)),
                pictures = listOf(Picture("a.jpg", 5.min), Picture("b.jpg", 32.min)), folder = Folder("Biology"),
            ),
            both.recording,
        )
        assertEquals(listOf(Mark(30.min, "Who is in which group")), combinationOf(phone, tablet, missed = " Who is in which group\n").recording.marks.filter { it !in both.recording.marks })
        // It makes no difference which one someone had open.
        val sameFromThere = combinationOf(tablet, phone)
        assertEquals(both.recording.copy(title = "tablet"), sameFromThere.recording)
        assertEquals(both.stretches, sameFromThere.stretches)
    }

    @Test
    fun whereBothRecordedTheMainOneCounts() {
        val phone = recording("phone", 0.0 to 30.0)
        val mac = recording("mac", -10.0 to 70.0).copy(marks = listOf(Mark(20.min), Mark(60.min)))
        val both = combinationOf(phone, mac)
        assertParts(listOf(Triple("mac", 0.0, 10 + OVERLAP), Triple("phone", 0.0, 30.0), Triple("mac", 40 - OVERLAP, 70.0)), both)
        assertEquals(emptyList(), both.recording.gaps)
        assertEquals(nine - 10.min, both.recording.createdAtMs)
        assertEquals(listOf(20.min + 5_000, 60.min + 10_000), both.recording.marks.map { it.atMs }, "ten minutes into the phone's part, and after it")
        val rest = combinationOf(mac, phone)
        assertFalse(rest.addsSomething)
        assertParts(listOf(Triple("mac", 0.0, 70.0)), rest)
    }

    @Test
    fun fillsHolesAndSilentCalls() {
        // Dropped after ten minutes, back five minutes later, and from 9:20 to 9:25 a call had the microphone.
        val phone = recording("phone", 0.0 to 10.0, 15.0 to 15.0).copy(gaps = listOf(Gap(10.min, 5.min), Gap(15.min, 5.min, silent = true)), marks = listOf(Mark(10.min, "missed it"), Mark(17.min, "on the phone")))
        val mac = recording("mac", 12.0 to 11.0)
        val both = combinationOf(phone, mac)
        assertParts(
            listOf(
                Triple("phone", 0.0, 10.0), Triple("mac", 0.0, 3 + OVERLAP), Triple("phone", 10.0, 15.0),
                Triple("mac", 8 - OVERLAP, 11.0), Triple("phone", 20.0, 25.0),
            ), both,
        )
        assertEquals(listOf(Gap(10.min, 2.min)), both.gaps.take(1), "until the other one began")
        val called = both.gaps.last()
        assertEquals(2.min, called.lostMs, "after the other one ended")
        assertEquals(listOf(10.0 to 2.0, called.atMs / 60_000.0 to 2.0), both.missing())
        assertEquals(10.min, both.recording.marks.first().atMs, "a note about a hole stays where the hole begins")
        assertEquals(phone.copy(id = "").gaps.size, combinationOf(phone, recording("later", 60.0 to 5.0)).recording.gaps.size - 1, "nothing fills them, so they stay")
    }

    /** It came back for three seconds, and then it was gone for good. */
    @Test
    fun aShortReturnStaysWhereItWas() {
        val phone = recording("phone", 0.0 to 10.0, 11.0 to 0.05).copy(gaps = listOf(Gap(10.min, 1.min)))
        val after = combinationOf(phone, recording("tablet", 10.5 to 20.0))
        assertEquals(listOf("phone", "tablet", "phone", "tablet"), after.stretches.map { it.id })
        assertEquals(listOf(Gap(10.min, 30_000)), after.recording.gaps)
        assertTrue(after.recording.clock.map { it.atMs }.zipWithNext().all { (a, b) -> a < b })
    }

    @Test
    fun aPauseIsNotMissing() {
        val phone = recording("phone", 0.0 to 10.0, 12.0 to 10.0)
        val both = combinationOf(phone, recording("tablet", 25.0 to 5.0))
        assertEquals(listOf(Gap(20.min, 3.min)), both.recording.gaps)
        assertEquals(listOf(Gap(20.min, 3.min)), both.gaps)
    }

    @Test
    fun aWrongClockDoesNotMixUpTheOrder() {
        // After ten minutes, the phone noticed that its clock was an hour ahead.
        val phone = recording("phone", 60.0 to 10.0, 10.0 to 20.0)
        val both = combinationOf(phone, recording("tablet", 35.0 to 5.0))
        assertEquals(listOf("phone", "phone", "tablet").sorted(), both.stretches.map { it.id }.sorted())
        assertEquals(listOf(0.0, 10.0), both.parts().filter { it.first == "phone" }.map { it.second })
        assertEquals(35.min, both.recording.durationMs)
    }

    @Test
    fun whenNobodyKnowsTheTimeSomeoneHasToSay() {
        val phone = recording("phone", 0.0 to 30.0)
        val friend = recording("friend", 500.0 to 20.0).copy(imported = true, clock = emptyList(), marks = listOf(Mark(1.min)))
        assertFalse(friend.isTimeKnown)
        val after = combinationOf(phone, friend)
        assertParts(listOf(Triple("phone", 0.0, 30.0), Triple("friend", 0.0, 20.0)), after)
        assertEquals(listOf(Gap(30.min, Gap.UNKNOWN)), after.recording.missing)
        assertEquals(listOf(nine, 31.min), listOf(after.recording.createdAtMs, after.recording.marks.single().atMs))
        for (before in listOf(combinationOf(phone, friend, otherFirst = true), combinationOf(friend, phone))) {
            assertParts(listOf(Triple("friend", 0.0, 20.0), Triple("phone", 0.0, 30.0)), before)
            assertEquals(ClockPoint(20.min, nine), before.recording.clock.last(), "only the phone knows what time it was")
            assertEquals(nine - 20.min, before.recording.createdAtMs)
            assertFalse(before.recording.imported)
        }
        val friends = combinationOf(friend, friend.copy(id = "other"))
        assertTrue(friends.recording.imported && friends.recording.clock.isEmpty())
        assertEquals(listOf(1.min, 21.min), friends.recording.marks.map { it.atMs })
    }

    @Test
    fun aThirdOneCanGoOnAsWell() {
        val two = combinationOf(recording("phone", 0.0 to 30.0), recording("tablet", 35.0 to 5.0)).recording.copy(id = "two", marks = listOf(Mark(30.min, "the exam")))
        val three = combinationOf(two, recording("mac", 41.0 to 19.0))
        assertEquals(listOf(Gap(30.min, 5.min), Gap(35.min, 1.min)), three.recording.gaps)
        assertEquals(listOf(Gap(35.min, 1.min)), three.gaps)
        assertEquals(listOf(Mark(30.min, "the exam")), three.recording.marks)
        val filled = combinationOf(two, recording("mac", 20.0 to 40.0))
        assertEquals(emptyList(), filled.recording.gaps)
        assertEquals(nine + 60.min, filled.stretches.last().endTimeMs)
    }

    @Test
    fun aNameThatSomeoneGaveCounts() {
        val biology = Folder("Biology")
        fun named(title: String, folder: Folder? = null, imported: Boolean = false) =
            recording(title, 0.0 to 5.0).run { copy(title = title.ifEmpty { defaultTitle(kind, createdAt, folder) }, folder = folder, imported = imported, clock = if (imported) emptyList() else clock) }
        fun titleOf(main: Recording, other: Recording) = combinationOf(main, other).recording.run { title to folder }
        assertEquals("Biology" to biology, titleOf(named("", biology), named("Recording 12", imported = true)))
        assertEquals("Mitosis" to biology, titleOf(named("", biology), named("Mitosis")))
        assertEquals("Mitosis" to biology, titleOf(named("Mitosis"), named("", biology)))
        assertEquals("Recording 12" to null, titleOf(named("Recording 12", imported = true), named("Recording 13", imported = true)))
        assertTrue(combinationOf(named(""), named("").copy(id = "b")).recording.isUnnamed)
    }
}
