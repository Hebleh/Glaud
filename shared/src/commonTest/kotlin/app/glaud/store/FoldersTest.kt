package app.glaud.store

import app.glaud.data.Folder
import app.glaud.data.MOST_TERMS
import app.glaud.data.Mark
import app.glaud.data.Person
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Role
import app.glaud.data.Segment
import app.glaud.data.Transcript
import app.glaud.data.defaultTitle
import app.glaud.data.readTerms
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoldersTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val library = Library(root)
    private val folders = library.folders
    private val lee = Person("Dr. Lee", Role.Professor)

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun folderOf(id: String) = library.get(id)?.folder

    @Test
    fun recordingsAreCalledLikeTheirFolder() {
        folders.save(Folder(" Biology 101 "))
        val biology = folders.find("biology 101")!!
        assertEquals("Biology 101", biology.name)
        val titles = RecordingKind.entries.map { library.create(it, folder = biology).title }
        assertEquals(listOf("Biology 101", "Biology 101 meeting", "Biology 101 voice note"), titles)
        assertFalse(library.items.value.any { it.recording.isUnnamed }, "so that nobody is asked for a name")
        val start = LocalDateTime.of(2026, 9, 8, 9, 0).atZone(ZoneId.systemDefault()).toInstant()
        assertEquals("Biology 101, 8 Sep 2026", library.create(RecordingKind.Class, start, biology).fileName)
        assertEquals("Class, Tue 8 Sep, 09:00", library.create(RecordingKind.Class, start).fileName, "says when it was already")
    }

    @Test
    fun movingChangesOnlyNamesThatNobodyTyped() {
        folders.save(Folder("Biology"))
        folders.save(Folder("Chemistry"))
        val id = library.create(RecordingKind.Class).id
        val unnamed = library.get(id)!!.title
        library.update(id) { it.into(folders.find("Biology")) }
        assertEquals("Biology", library.get(id)?.title)
        library.update(id) { it.into(folders.find("Chemistry")) }
        assertEquals("Chemistry", library.get(id)?.title)
        library.update(id) { it.into(null) }
        assertEquals(unnamed, library.get(id)?.title)
        library.update(id) { it.copy(title = "Enzymes").into(folders.find("Biology")) }
        assertEquals("Enzymes" to "Biology", library.get(id)?.let { it.title to it.folder?.name })
    }

    @Test
    fun whatIsKnownAboutAFolderReachesAllItsRecordings() {
        folders.save(Folder("Biology"))
        val old = library.create(RecordingKind.Class, folder = folders.find("Biology")).id
        val other = library.create(RecordingKind.Class).id
        folders.save(folders.find("Biology")!!.copy(group = "3", people = listOf(lee), terms = listOf("Cima")))
        assertEquals(listOf("3", "Dr. Lee", "Cima"), folderOf(old)!!.let { listOf(it.group, it.people.single().name, it.terms.single()) })
        assertEquals(listOf("Cima"), library.get(old)?.terms)
        assertNull(folderOf(other))

        val reopened = Library(root)
        assertEquals(folders.all.value, reopened.folders.all.value)
        assertEquals(listOf(lee), reopened.get(old)?.folder?.people)
        reopened.saveTranscript(old, Transcript(listOf(Segment(0, 1_000, "Hello"))))
        reopened.delete(other)
        assertEquals(listOf(lee), reopened.get(old)?.folder?.people, "also after everything was read again")
        assertTrue(reopened.items.value.single().hasTranscript)
    }

    @Test
    fun aNewNameReachesTheRecordings() {
        folders.save(Folder("Bio", people = listOf(lee)))
        folders.save(Folder("Chemistry"))
        val lecture = library.create(RecordingKind.Class, folder = folders.find("Bio")).id
        val named = library.create(RecordingKind.Meeting, folder = folders.find("Bio"), title = "Poster").id
        folders.save(folders.find("Bio")!!.copy(name = "chemistry"), instead = "Bio")
        assertEquals(listOf("Bio", "Chemistry"), folders.all.value.map { it.name }, "that name is taken")
        folders.save(folders.find("Bio")!!.copy(name = "Biology 101"), instead = "Bio")
        for (now in listOf(library, Library(root))) {
            assertEquals(listOf("Biology 101", "Chemistry"), now.folders.all.value.map { it.name })
            assertEquals("Biology 101" to listOf(lee), now.get(lecture)?.let { it.title to it.folder?.people })
            assertEquals("Poster" to "Biology 101", now.get(named)?.let { it.title to it.folder?.name })
        }
    }

    @Test
    fun aNewFolderTakesInWhatIsCalledLikeItAlready() {
        val same = library.create(RecordingKind.Class, title = "biology 101").id
        val other = library.create(RecordingKind.Class, title = "Biology 101: Photosynthesis").id
        folders.save(Folder("Biology 101"))
        assertEquals("Biology 101", folderOf(same)?.name)
        assertNull(folderOf(other))
    }

    @Test
    fun recordingsStayWhenTheirFolderGoes() {
        folders.save(Folder("Biology"))
        val id = library.create(RecordingKind.Class, folder = folders.find("Biology")).id
        folders.delete("Biology")
        for (now in listOf(library, Library(root))) {
            assertEquals(emptyList(), now.folders.all.value)
            assertEquals("Biology", now.get(id)?.title)
            assertNull(now.get(id)?.folder)
        }
    }

    @Test
    fun damagedOrMissingFoldersComeBackFromTheRecordings() {
        folders.save(Folder("Biology", people = listOf(lee)))
        val id = library.create(RecordingKind.Class, folder = folders.find("Biology")).id
        File(root, "folders.json").writeText("[{ damaged")
        assertEquals(listOf(lee), Library(root).folders.find("Biology")?.people)

        File(root, "folders.json").delete()
        File(root, "folders.json").mkdirs() // nothing can be read or written there
        val broken = Library(root)
        assertEquals("Biology", broken.get(id)?.folder?.name)
        broken.folders.save(Folder("Chemistry"))
        assertEquals("Chemistry", broken.create(RecordingKind.Class, folder = broken.folders.find("Chemistry")).title)
    }

    @Test
    fun whatIsRestoredFollowsItsFolder() {
        for (name in listOf("Bio", "Chemistry")) folders.save(Folder(name))
        val (renamed, deleted) = listOf("Bio", "Chemistry").map { name -> library.create(RecordingKind.Class, folder = folders.find(name)).id.also(library::delete) }
        folders.save(folders.find("Bio")!!.copy(name = "Biology"), instead = "Bio")
        folders.delete("Chemistry")
        library.restore(renamed)
        library.restore(deleted)
        for (now in listOf(library, Library(root))) {
            assertEquals("Biology" to "Biology", now.get(renamed)?.let { it.title to it.folder?.name })
            assertNull(now.get(deleted)!!.folder)
            assertEquals(listOf("Biology"), now.folders.all.value.map { it.name })
        }
    }

    @Test
    fun theLatestVersionCountsUnlessItSaysNothing() {
        val computer = Folder("Biology", group = "3", people = listOf(lee), terms = listOf("Seema"), changedAtMs = 1)
        val phone = Folder("biology", terms = listOf("Cima"), changedAtMs = 2)
        val merged = Folder("biology", "3", listOf(lee), listOf("Cima"), changedAtMs = 2)
        assertEquals(merged, computer.mergedWith(phone))
        assertEquals(merged, phone.mergedWith(computer))
        folders.learn(listOf(computer, phone, computer, Folder(" ")))
        assertEquals(listOf(merged), folders.all.value)
    }

    @Test
    fun peopleFromBothDevicesComeTogether() {
        val ana = Person("Ana", Role.Member)
        val ben = Person("Ben", Role.Member)
        val before = Folder("Biology", people = listOf(ana), changedAtMs = 1)
        val phone = before.with(ben).copy(changedAtMs = 2)
        val computer = before.with(lee).with(Person("Anna", Role.Member), instead = "Ana").copy(changedAtMs = 3)
        val both = phone.mergedWith(computer)
        assertEquals(both, computer.mergedWith(phone))
        assertEquals(listOf("Dr. Lee", "Anna", "Ben"), both.people.map { it.name })
        assertEquals(both, both.mergedWith(before), "Ana was only a mistake")
        val left = both.without("Ben").copy(changedAtMs = 4)
        assertEquals(left, phone.mergedWith(left))
        assertEquals(listOf("Dr. Lee", "Anna", "Ben"), left.with(ben).copy(changedAtMs = 5).mergedWith(left).people.map { it.name })
    }

    @Test
    fun whatIsGoneDoesNotComeBackFromAnotherDevice() {
        for (name in listOf("Bio", "Chemistry", "Physics")) folders.save(Folder(name))
        val other = Library(File(root, "other").apply { mkdirs() })
        other.folders.learn(folders.withGone)
        val (lecture, experiment) = listOf("Bio", "Chemistry").map { other.create(RecordingKind.Class, folder = other.folders.find(it)).id }
        folders.save(folders.find("Bio")!!.copy(name = "Biology"), instead = "Bio")
        folders.save(folders.find("Biology")!!.copy(name = "Biology 101"), instead = "Biology")
        folders.delete("Chemistry")
        for (i in 1..2) {
            folders.learn(other.folders.withGone)
            other.folders.learn(folders.withGone)
        }
        for (now in listOf(folders, other.folders, Library(File(root, "other")).folders)) assertEquals(listOf("Biology 101", "Physics"), now.all.value.map { it.name })
        assertEquals("Biology 101" to "Biology 101", other.get(lecture)?.let { it.title to it.folder?.name })
        assertEquals("Chemistry" to null, other.get(experiment)?.let { it.title to it.folder?.name })

        other.folders.save(Folder("chemistry", group = "4"))
        folders.learn(other.folders.withGone)
        assertEquals("4", folders.find("Chemistry")?.group, "someone needs it again")
        folders.learn(listOf(Folder("A", changedAtMs = 9, goneTo = "B"), Folder("B", changedAtMs = 9, goneTo = "A")))
        assertNull(folders.current(Folder("A")), "which should not happen, but must not hang either")
    }

    @Test
    fun suggestsTheFolderOfTheSameClass() {
        fun at(day: Int, hour: Int, folder: String?): Recording {
            val time = LocalDateTime.of(2026, 9, day, hour, 0).atZone(ZoneId.systemDefault()).toInstant()
            return Recording("202609%02d-%02d0000-abcd".format(day, hour), defaultTitle(RecordingKind.Class, time), RecordingKind.Class, time.toEpochMilli(), folder = folder?.let(::Folder))
        }
        val now = at(15, 9, null).run { copy(createdAtMs = createdAtMs + 20 * 60_000) }
        val all = listOf(at(14, 9, "Physics"), at(8, 9, "Biology"), at(8, 14, "Chemistry"), at(1, 9, "Biology"), now)
        val suggested = suggestFolders(now, listOf("Biology", "Chemistry", "Empty", "Physics").map(::Folder), all)
        assertEquals(listOf("Biology", "Physics", "Chemistry", "Empty"), suggested.map { it.name })
    }

    @Test
    fun readsWhatSomeoneTyped() {
        assertEquals(listOf("Cima", "Siobhan Nguyen", "ΔG"), readTerms(" Cima, Siobhan Nguyen;\nCima,, - ,ΔG"))
        assertEquals(MOST_TERMS, readTerms((1..500).joinToString { "term $it" }).size)
        assertEquals(emptyList(), readTerms(" "))
    }

    @Test
    fun onlyChangesThatMatterAreSent() {
        val recording = Recording("20260909-090000-abcd", "Class", RecordingKind.Class, Instant.now().toEpochMilli())
        assertEquals(listOf(recording.title, recording.pictures).hashCode(), recording.details, "or the paired computer would get every old recording again after an update")
        val inFolder = recording.copy(folder = Folder("Biology"))
        val hashes = listOf(recording, inFolder, inFolder.copy(folder = Folder("Chemistry")), inFolder.copy(marks = listOf(Mark(5, "Exam")))).map { it.details }
        assertEquals(hashes.distinct(), hashes)
        assertEquals(listOf<Any>("Class", emptyList<String>(), "Biology").hashCode(), inFolder.details, "the same after the next start")
        assertEquals(inFolder.details, inFolder.copy(folder = Folder("Biology", people = listOf(lee), changedAtMs = 5), marks = listOf(Mark(5))).details, "folders travel by themselves, and stars with the sound")
    }
}
