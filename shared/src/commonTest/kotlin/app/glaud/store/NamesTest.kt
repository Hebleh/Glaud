package app.glaud.store

import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class NamesTest {
    private val now = Recording("20260909-090000-abcd", "Class, Wed 9 Sep, 09:00", RecordingKind.Class, 9)

    @Test
    fun termsComeAlongWithTheName() {
        val all = listOf(
            now,
            now.copy(id = "a", title = "Biology 101", createdAtMs = 1, terms = listOf("exergonic")),
            now.copy(id = "b", title = "Biology 101", createdAtMs = 2, terms = listOf("exergonic", "Cima")),
            now.copy(id = "c", title = "Chemistry", createdAtMs = 3),
        )
        assertEquals(listOf("exergonic", "Cima"), termsFor("biology 101", now, all), "from last time")
        val named = now.copy(title = "Biolgy 101", terms = listOf("rubisco"))
        assertEquals(listOf("rubisco"), termsFor("Biolgy 101", named, all), "nothing changed")
        assertEquals(listOf("rubisco"), termsFor("Biology 1", named, all), "nothing else is called like this")
        assertEquals(emptyList(), termsFor("Chemistry", named, all), "another class")
    }

    @Test
    fun readsWhatSomeoneTyped() {
        assertEquals(listOf("Cima", "Siobhan Nguyen", "ΔG"), readTerms(" Cima, Siobhan Nguyen;\nCima,, - ,ΔG"))
        assertEquals(MOST_TERMS, readTerms((1..500).joinToString { "term $it" }).size)
        assertEquals(emptyList(), readTerms(" "))
    }

    /** Otherwise, the paired computer would get every old recording again after an update. */
    @Test
    fun recordingsWithoutTermsHaveNotChanged() {
        assertEquals(listOf(now.title, now.pictures).hashCode(), now.details)
        assertNotEquals(now.details, now.copy(terms = listOf("Cima")).details)
    }
}
