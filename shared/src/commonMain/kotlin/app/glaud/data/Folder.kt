package app.glaud.data

import kotlinx.serialization.Serializable

/** What someone is to the user, in one [Folder]. */
enum class Role(val label: String) { Professor("Professor"), Member("My group"), Other("Someone else") }

/** Someone who speaks in the recordings of a folder. */
@Serializable
data class Person(val name: String, val role: Role = Role.Other)

/**
 * A class, or anything else that keeps coming back. Its [name] tells it apart from the others, whatever the case.
 *
 * Every recording in it has a copy of all this. So whatever works on one recording, here or on another device, needs
 * nothing else, and the folders can be put together again from the recordings.
 */
@Serializable
data class Folder(
    val name: String,
    /** The number or name of the user's own group in this class. */
    val group: String = "",
    val people: List<Person> = emptyList(),
    /** Names and terms that come up, spelled correctly. The transcripts are checked for them, and whatever writes a summary gets them. */
    val terms: List<String> = emptyList(),
    val changedAtMs: Long = 0,
    /** Names of people who were taken out, so that they do not come back from another device. */
    val formerPeople: List<String> = emptyList(),
    /** Only if it is gone: the name of the folder that it has become, or nothing if it was deleted. */
    val goneTo: String? = null,
) {
    /** Like "Group 3", or the name that the group gave itself. */
    val groupLabel: String? get() = group.ifBlank { null }?.let { if (it.length < 3 || it.all(Char::isDigit)) "Group $it" else it }

    fun isCalled(name: String?) = this.name.equals(name?.trim(), ignoreCase = true)

    /** Adds a [person], or puts them in the place of the one called [instead]. */
    fun with(person: Person, instead: String? = null): Folder {
        val others = if (instead == null || instead == person.name) this else without(instead)
        return others.copy(people = (others.people.filterNot { it.name == person.name } + person).sortedBy { it.role }, formerPeople = others.formerPeople - person.name)
    }

    fun without(name: String) = copy(people = people.filterNot { it.name == name }, formerPeople = formerPeople - name + name)

    /**
     * What two devices know about the same folder. The later version counts, but where it says nothing, the other one still
     * does. People come together from both, because naming a speaker adds them on either one.
     */
    fun mergedWith(other: Folder): Folder {
        val (older, newer) = if (other.changedAtMs > changedAtMs) this to other else other to this
        if (newer.goneTo != null || older.goneTo != null) return newer
        val known = newer.people.map { it.name }.toSet()
        return newer.copy(
            group = newer.group.ifEmpty { older.group },
            people = (newer.people + older.people.filter { it.name !in known && it.name !in newer.formerPeople }).sortedBy { it.role },
            terms = newer.terms.ifEmpty { older.terms },
            formerPeople = (newer.formerPeople + older.formerPeople).distinct() - known,
        )
    }
}

/** What someone typed as a list, one after the other. Longer lists cost more than they help, because then almost everything sounds like one of them. */
fun readTerms(typed: String): List<String> =
    typed.split(',', ';', '\n').map { it.trim().take(60) }.filter { it.any(Char::isLetterOrDigit) }.distinct().take(MOST_TERMS)

const val MOST_TERMS = 100
