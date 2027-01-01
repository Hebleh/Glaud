package app.glaud.store

import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.data.Gap
import app.glaud.data.Mark
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import app.glaud.data.combinationOf
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryTest {
    private val root = Files.createTempDirectory("glaud").toFile()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun remembersEverythingAcrossRestarts() {
        val id = Library(root).run {
            val recording = create(RecordingKind.Class)
            update(recording.id) { it.copy(title = "Biology 101", durationMs = 5_000, marks = listOf(Mark(1_000, "exam"))) }
            saveTranscript(recording.id, Transcript(listOf(Segment(0, 1_000, "Hello"))))
            updateSettings { it.copy(chatApp = ChatApp.Claude) }
            recording.id
        }
        val reopened = Library(root)
        assertEquals("Biology 101", reopened.get(id)?.title)
        assertEquals("exam", reopened.get(id)?.marks?.single()?.note)
        assertEquals("Hello", reopened.transcript(id)?.segments?.single()?.text)
        assertEquals(ChatApp.Claude, reopened.settings.value.chatApp)
        val item = reopened.items.value.single()
        assertTrue(item.hasTranscript && !item.hasSummary)
        reopened.delete(id)
        assertTrue(Library(root).items.value.isEmpty())
    }

    @Test
    fun notesKeepTheirPlace() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        val before = library.get(id)!!.details
        library.update(id) { it.copy(marks = listOf(Mark(3_000))) }
        assertEquals(before, library.get(id)!!.details, "or the paired computer would get every old recording again after an update")
        library.writeNote(id, 5_000, " ask about the exam ")
        repeat(2) { library.writeNote(id, 1_000, "Room 4B") }
        assertEquals(listOf(Mark(1_000, "Room 4B"), Mark(3_000), Mark(5_000, "ask about the exam")), Library(root).get(id)?.marks)
        assertNotEquals(before, library.get(id)!!.details)
        library.writeNote(id, 5_000, "the exam is in May", instead = Mark(5_000, "ask about the exam"))
        library.writeNote(id, 1_000, "", instead = Mark(1_000, "Room 4B"))
        assertEquals(listOf(Mark(5_000, "the exam is in May")), library.get(id)?.notes)
        assertEquals(2, library.get(id)?.marks?.size, "a star is no note")
        assertEquals(listOf(Mark(5_000, "ask about the exam"), Mark(1_000, "Room 4B")), library.get(id)?.removedNotes)
    }

    @Test
    fun settingsStillCountWhenTheyCannotBeSaved() {
        val library = Library(root)
        library.updateSettings { it.copy(transcribeAutomatically = false) }
        File(root, "settings.json.tmp").mkdirs() // nothing can be written there now, like on a full storage
        library.updateSettings { it.copy(chatApp = ChatApp.Claude) }
        assertEquals(ChatApp.Claude, library.settings.value.chatApp)
        assertEquals(false, Library(root).settings.value.transcribeAutomatically, "what was saved before is still there")
    }

    /** Windows refuses to replace a file that something has open. A folder that cannot be changed does the same elsewhere. */
    @Test
    fun savesAsSoonAsNothingIsInTheWay() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        val folder = library.audioFile(id).parentFile
        File(folder, "recording.json.tmp").createNewFile() // so that only the last step fails
        val open = File(folder, "recording.json").inputStream()
        folder.setWritable(false)
        val release = thread {
            Thread.sleep(300)
            open.close()
            folder.setWritable(true)
        }
        library.update(id) { it.copy(title = "Biology 101") }
        release.join()
        assertEquals("Biology 101", Library(root).get(id)?.title)
    }

    @Test
    fun activeMarkerWaitsForAWindowsLock() {
        val library = Library(root)
        library.setActive(library.create(RecordingKind.Class).id)
        val open = FileInputStream(library.activeFile)
        root.setWritable(false)
        val release = thread {
            Thread.sleep(300)
            open.close()
            root.setWritable(true)
        }
        try {
            library.setActive(null)
        } finally {
            release.join()
            root.setWritable(true)
        }
        assertTrue(!library.activeFile.exists())
    }

    @Test
    fun recoversARecordingThatWasCutShort() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        val writer = OggOpusWriter(library.audioFile(id))
        writer.write(ShortArray(SAMPLE_RATE * 7))
        // The app dies here. On the next start the length comes from the audio itself.
        val duration = Library(root).get(id)?.durationMs ?: 0
        writer.close()
        assertTrue(duration in 6_000..7_000, "got $duration")
    }

    @Test
    fun rebuildsARecordingWhoseDetailsAreDamaged() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        OggOpusWriter(library.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * 7)) }
        for (damaged in listOf("", "{ cut o")) {
            File(root, "recordings/$id/recording.json").writeText(damaged)
            val recovered = Library(root).get(id)!!
            assertEquals(7_000, recovered.durationMs)
            assertTrue(recovered.title.startsWith("Recovered"))
        }
        assertTrue(library.audioFile(id).length() > 0)
    }

    @Test
    fun deletedRecordingsCanBeBroughtBack() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class, title = "Physics").id
        OggOpusWriter(library.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * 2)) }
        library.update(id) { it.copy(durationMs = 2_000) }
        library.delete(id)
        assertTrue(library.items.value.isEmpty())
        val reopened = Library(root)
        assertEquals("Physics", reopened.trash.value.single().title)
        reopened.restore(id)
        assertEquals("Physics", reopened.items.value.single().recording.title)
        assertTrue(reopened.audioFile(id).length() > 0 && reopened.trash.value.isEmpty())

        reopened.delete(id)
        val info = File(root, "trash/$id/recording.json")
        val month = Library.KEEP_DELETED_DAYS * 24 * 3_600_000L
        fun age(ms: Long) = info.writeText(info.readText().replace(Regex("\"deletedAtMs\": *\\d+"), "\"deletedAtMs\": ${System.currentTimeMillis() - ms}"))
        age(month - 60_000)
        assertEquals(1, Library(root).apply { emptyOldTrash() }.trash.value.size)
        age(month + 60_000)
        val gone = ArrayList<String>()
        Library(root).run { onDeletedForever = { gone += it }; emptyOldTrash() }
        assertEquals(listOf(id), gone)
        assertTrue(Library(root).trash.value.isEmpty() && !info.exists())
    }

    @Test
    fun canDeleteWhenNothingCanBeWritten() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class, title = "Physics").id
        File(root, "recordings/$id/recording.json.tmp").mkdir()
        library.delete(id)
        assertTrue(library.items.value.isEmpty())
        assertEquals("Physics", Library(root).apply { emptyOldTrash() }.trash.value.single().title)
    }

    @Test
    fun makesOneRecordingOutOfTwo() {
        File(root, "draft/pictures").mkdirs() // the app died while it did this before
        val library = Library(root)
        fun record(minute: Int, seconds: Int): Recording {
            val id = library.create(RecordingKind.Class, Instant.parse("2026-09-01T09:00:00Z").plusSeconds(60L * minute)).id
            OggOpusWriter(library.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * seconds)) }
            library.addPicture(id, byteArrayOf(minute.toByte()), "jpg", atMs = 1_000, takenAtMs = null)
            library.update(id) { it.copy(durationMs = seconds * 1_000L) }
            return library.get(id)!!
        }
        val two = listOf(record(0, 7), record(1, 5))
        val combination = combinationOf(two[0], two[1], missed = "The exam")
        val both = library.create(combination)
        assertEquals(both, Library(root).get(both.id))
        assertEquals(both.durationMs, OggOpusReader.durationMs(library.audioFile(both.id)))
        assertTrue(both.durationMs!! in 12_000..12_040)
        assertEquals(listOf(Gap(7_000, 53_000)) to listOf(Mark(7_000, "The exam")), both.gaps to both.notes)
        assertEquals(listOf<Byte>(0, 1), both.pictures.map { library.pictureFile(both.id, it.file).readBytes().single() })
        assertEquals(two.toSet(), library.items.value.map { it.recording }.toSet() - both, "the two are as they were")

        // Several at once do not get in each other's way.
        val others = (1..4).map { CompletableFuture.supplyAsync { library.create(combination) } }.map { it.get() }
        assertEquals(List(4) { both.durationMs }, others.map { OggOpusReader.durationMs(library.audioFile(it.id)) })

        // If one of the two cannot be read, nothing happens.
        val before = library.items.value
        library.audioFile(two[1].id).delete()
        assertFailsWith<IOException> { library.create(combination) }
        assertEquals(before, library.items.value)
        assertFalse(File(root, "draft").exists())
    }

    @Test
    fun aDeletedRecordingIsNotContinued() {
        val id = Library(root).run { create(RecordingKind.Class).id.also(::setActive) }
        val library = Library(root)
        assertEquals(id, library.interrupted)
        library.delete(id)
        assertNull(library.interrupted)
        assertFalse(library.activeFile.exists())
    }

    @Test
    fun remembersWhichRecordingWasRunning() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        library.setActive(id)
        val writer = OggOpusWriter(library.audioFile(id))
        writer.write(ShortArray(SAMPLE_RATE * 7))
        assertEquals(id, Library(root).interrupted)
        assertEquals(id, Library(root).worthContinuing())
        library.audioFile(id).setLastModified(System.currentTimeMillis() - 3_600_000)
        assertNull(Library(root).worthContinuing(), "an hour later nobody expects it to go on")
        library.audioFile(id).setLastModified(System.currentTimeMillis())
        library.update(id) { it.copy(gaps = List(4) { n -> Gap(1_000L * n, 2_000) }) }
        assertNull(Library(root).worthContinuing(), "it keeps failing")
        library.update(id) { it.copy(gaps = List(4) { n -> Gap(600_000L * n, 2_000) }) }
        assertEquals(id, Library(root).worthContinuing())
        writer.close()
        library.setActive(null)
        assertNull(Library(root).interrupted)
    }

    @Test
    fun startsWithFoldersThatSomeoneCopiedOrRenamed() {
        val id = Library(root).create(RecordingKind.Class, title = "Biology").id
        val folder = File(root, "recordings")
        File(folder, id).copyRecursively(File(folder, "$id copy"))
        File(folder, "Biology").mkdir()
        File(folder, "Biology/recording.json").writeText(File(folder, "$id/recording.json").readText().replace(id, "Biology"))
        File(folder, id).copyRecursively(File(folder, "20260101-090000-copy")) // only the name fits, so it is a recording of its own

        val library = Library(root)
        assertEquals(setOf(id, "20260101-090000-copy"), library.items.value.map { it.recording.id }.toSet())
        assertEquals(2, library.items.value.size)
        assertTrue(File(folder, "Biology").exists() && File(folder, "$id copy").exists())

        library.delete("20260101-090000-copy")
        library.restore("20260101-090000-copy")
        assertEquals(2, library.items.value.size)
    }

    @Test
    fun surviveDamagedFiles() {
        File(root, "settings.json").writeText("{ not json")
        File(root, "recordings/20260101-000000-abcd").mkdirs()
        val library = Library(root)
        assertEquals(Settings(), library.settings.value)
        assertTrue(library.items.value.isEmpty())
    }

    @Test
    fun namingASpeakerTeachesTheVoice() {
        val library = Library(root)
        val id = library.create(RecordingKind.Meeting).id
        library.saveTranscript(id, Transcript(listOf(Segment(0, 1, "Hi", 0)), listOf(Speaker(0, voiceprint = listOf(1f, 0f)))))
        library.nameSpeaker(id, 0, " Dr. Lee ")
        assertEquals("Dr. Lee", library.transcript(id)?.speakers?.single()?.name)
        assertEquals("Dr. Lee", Library(root).voices.all.value.single().name)
        library.nameSpeaker(id, 0, "")
        assertEquals("Speaker 1", library.transcript(id)?.speakers?.single()?.label)
    }

    @Test
    fun rejectsIdsThatEscapeTheFolder() {
        assertFailsWith<IllegalArgumentException> { Library(root).audioFile("../../secrets") }
    }
}
