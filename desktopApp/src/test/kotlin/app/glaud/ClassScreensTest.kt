package app.glaud

import app.glaud.audio.OggOpusWriter
import app.glaud.audio.PcmSource
import app.glaud.audio.SAMPLE_RATE
import app.glaud.data.Folder
import app.glaud.data.Gap
import app.glaud.data.ME
import app.glaud.data.Mark
import app.glaud.data.Person
import app.glaud.data.RecordingKind
import app.glaud.data.Role
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import app.glaud.ui.AppModel
import app.glaud.ui.Platform
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.time.Duration
import java.time.Instant
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** What people do before, during and after a class: folders, names, notes and speakers. */
class ClassScreensTest : DrawnScreens() {
    @Test
    fun aRecordingIsEasyToName() {
        addLecture()
        app.startRecording(RecordingKind.Class)
        val id = runBlocking { withTimeout(30_000) { app.glaud.recorder.live.first { (it?.elapsedMs ?: 0) > 500 } } }!!.id
        assertTrue(app.pictures.add(Copied(board("Now"), DataFlavor.imageFlavor)))
        waitForPictures(id, 1)
        draw("computer-running-unnamed", 1680, 1110)
        draw("phone-running-unnamed", 630, 1290, AppModel(app.glaud, object : Platform by app { override val isPhone = true; override val pictureHint = null }))
        app.glaud.recorder.stop()

        // Whatever makes a file asks for the name first, and goes on afterwards.
        app.model.sendFileToChat(id)
        val waiting = assertNotNull(app.model.naming)
        draw("computer-asks-for-a-name", 1680, 1110)
        app.model.naming = null
        app.glaud.rename(waiting.id, "  Biology 101 ")
        assertEquals("Biology 101", app.glaud.library.get(id)?.title)
        app.model.onceNamed(id) { app.glaud.rename(id, "asked again") }
        assertEquals("asked again", app.glaud.library.get(id)?.title)
        assertNull(app.model.naming)
    }

    /** It is how people see that sound arrives. Nothing else on the screen listens to the loudness. */
    @Test
    fun theLevelMeterFollowsTheVoice() {
        val voice = object : PcmSource {
            override fun read(buffer: ShortArray): Int {
                Thread.sleep(20)
                return buffer.apply { fill(3_000) }.size // 65% on the meter
            }
            override fun close() = Unit
        }
        app.glaud.recorder.start(RecordingKind.Class) { voice }
        runBlocking { withTimeout(30_000) { app.glaud.recorder.level.first { it > 0 } } }
        draw("computer-running-voice", 1680, 1110)
        app.glaud.recorder.stop()
        val picture = ImageIO.read(File("build/screens/computer-running-voice.png"))
        val colors = setOf(0x93CDB8, 0x2C5F50) // at night and by day
        val longest = (0 until picture.height).maxOf { y -> (0 until 570).count { x -> picture.getRGB(x, y) and 0xFFFFFF in colors } }
        assertEquals(0.65, longest / 474.0, 0.02, "the meter is 474 wide")
    }

    @Test
    fun notesAreWrittenWhileItRecords() {
        val lecture = addLecture()
        app.model.write(lecture, 62_000, "Compare this with last week.\nPage 212 in the book.")
        assertEquals(emptyList(), app.glaud.library.get(lecture)?.notes, "not before it is done")
        app.startRecording(RecordingKind.Class)
        val id = runBlocking { withTimeout(30_000) { app.glaud.recorder.live.first { (it?.elapsedMs ?: 0) > 1_200 } } }!!.id
        app.model.write(id, 100, "Office hours are")
        assertEquals(62_000, app.glaud.library.get(lecture)?.notes?.single()?.atMs, "the other one is kept")
        app.model.write(id, 300, "Office hours are on Tuesday")
        app.model.saveNote()
        assertNull(app.model.draft)
        assertEquals(listOf(Mark(100, "Office hours are on Tuesday")), app.glaud.library.get(id)?.marks)
        app.model.write(id, 400, "Read chapter")
        draw("computer-running-notes", 1680, 1110)
        draw("phone-running-notes", 630, 1290, AppModel(app.glaud, object : Platform by app { override val isPhone = true; override val pictureHint = null }).apply { write(id, 400, "Read chapter") })
        app.glaud.recorder.stop()
        runBlocking { withTimeout(30_000) { app.glaud.library.items.first { items -> items.any { it.recording.id == id && it.recording.notes.size == 2 } } } }

        app.model.open(lecture)
        draw("phone-recording-notes", 630, 1290)
        File(root, "recordings/$lecture/summary.md").delete()
        draw("phone-transcript-notes", 630, 1290)
    }

    /** The phone gave up after 40 minutes, and five minutes later the tablet went on. */
    @Test
    fun oneRecordingIsMadeOutOfTwo() {
        val library = app.glaud.library
        fun record(at: String, seconds: Int, title: String? = null): String {
            val id = library.create(RecordingKind.Class, Instant.parse("2026-09-01T$at:00Z")).id
            OggOpusWriter(library.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * seconds)) }
            library.update(id) { it.copy(durationMs = seconds * 1_000L, title = title ?: it.title) }
            return id
        }
        val (phone, tablet) = record("09:00", 2_400, "Mitosis") to record("09:45", 1_200)
        record("15:00", 60, "Study group")
        library.saveTranscript(phone, Transcript(listOf(Segment(0, 2_399_000, "And now we come to the exam."))))
        app.model.open(phone)
        draw("phone-combine", 630, 1290, AppModel(app.glaud, object : Platform by app { override val isPhone = true }).apply { open(phone) }) { click("Combine with another one") }
        draw("computer-combine", 1680, 1110) {
            click("Combine with another one")
            assertTrue(shows("05:00 after this one"))
            click("05:00 after this one")
            assertTrue(shows("05:00 between them was not recorded."))
            type("She said what is in the exam")
            save("computer-combine-note")
            click("Combine")
        }
        runBlocking { withTimeout(30_000) { library.trash.first { it.size == 2 } } }
        assertEquals(setOf(phone, tablet), library.trash.value.map { it.id }.toSet())
        val both = library.get(app.model.openRecording!!)!!
        assertEquals("Mitosis" to listOf(Mark(2_400_000, "She said what is in the exam")), both.title to both.marks)
        assertNull(app.model.message)

        // Anywhere else that something is missing, a tap asks for the same.
        library.update(both.id) { it.copy(gaps = it.gaps + Gap(3_000_000, 120_000)) }
        library.saveTranscript(both.id, Transcript(listOf(Segment(0, 2_399_000, "And now we come to the exam."), Segment(2_400_000, 3_500_000, "Any questions about that?"))))
        draw("computer-combined", 1680, 1110) {
            assertTrue(shows("(05:00 not recorded here)") && shows("She said what is in the exam"))
            click("What was missed?")
            type("Homework")
            click("Save")
        }
        assertEquals(listOf(2_400_000L, 3_000_000L), library.get(both.id)!!.notes.map { it.atMs })
        draw("phone-combined", 630, 1290)
    }

    @Test
    fun voicesGetNames() {
        val glaud = app.glaud
        fun folder() = glaud.library.folders.find("Biology 101")!!
        fun on(phone: Platform, change: AppModel.() -> Unit) = AppModel(glaud, phone).apply(change)
        val phone = object : Platform by app { override val isPhone = true; override val pictureHint = null }
        glaud.saveFolder(Folder("Biology 101", group = "3"))
        app.model.openFolder = "Biology 101"
        draw("phone-people-nobody", 630, 1290)
        for (person in listOf(Person("Ana", Role.Member), Person("Dr. Lee", Role.Professor), Person("Ben", Role.Member))) glaud.savePerson(folder(), person)
        assertEquals(listOf("Dr. Lee", "Ana", "Ben"), folder().people.map { it.name })

        app.startRecording(RecordingKind.Class, folder())
        val running = runBlocking { withTimeout(30_000) { glaud.recorder.live.first { (it?.elapsedMs ?: 0) > 1_200 } } }!!.id
        glaud.noteTalking(running, 1_000, Person("Cleo", Role.Member))
        assertEquals(listOf("Dr. Lee", "Ana", "Ben", "Cleo"), folder().people.map { it.name })
        draw("computer-running-people", 1680, 1110)
        draw("phone-running-people", 630, 1290, on(phone) { openFolder = "Biology 101" })
        glaud.recorder.stop()

        val voices = listOf(listOf(1f, 0f, 0f), listOf(0f, 1f, 0f), listOf(0f, 0f, 1f))
        fun addDiscussion(title: String): String {
            val id = glaud.library.create(RecordingKind.Class, folder = folder(), title = title).id
            glaud.library.update(id) { it.copy(durationMs = 240_000) }
            val said = listOf("Welcome back. Today you plan your posters.", "I can write the introduction.", "Then I will do the measurements.")
            glaud.library.finishTranscript(id, Transcript(said.mapIndexed { i, text -> Segment(i * 60_000L, i * 60_000L + 50_000 - i * 10_000, text, i) }, voices.mapIndexed { i, voice -> Speaker(i, voiceprint = voice) }))
            return id
        }
        val first = addDiscussion("Posters")
        app.model.open(first)
        draw("phone-who-is-the-first", 630, 1290)
        glaud.nameSpeaker(first, 0, Person("Dr. Lee", Role.Professor))
        glaud.nameSpeaker(first, 1, Person(ME))
        draw("phone-who-is-the-last", 630, 1290)
        draw("computer-who-is-the-last", 1680, 1110)
        glaud.nameSpeaker(first, 2, null)
        assertEquals(listOf("Dr. Lee", ME, "Speaker 3"), glaud.library.transcript(first)!!.speakers.map { it.label })

        val second = addDiscussion("More posters")
        app.model.open(second)
        assertEquals(listOf("Dr. Lee", ME, null), glaud.library.transcript(second)!!.speakers.map { it.name })
        draw("phone-knows-the-voices", 630, 1290)
        app.model.back()
        draw("phone-people", 630, 1290)
        draw("phone-person", 630, 1290) { click("Dr. Lee") }
        draw("computer-people", 1680, 1110)
    }

    @Test
    fun aFolderOpensWhereItsRecordButtonIs() {
        for (name in 'A'..'L') app.glaud.saveFolder(Folder("Class $name"))
        for (week in 1..15) app.glaud.library.run {
            create(RecordingKind.Class, Instant.parse("2026-09-01T09:00:00Z").plus(Duration.ofDays(7L * week)), folders.find("Class K"), title = "Week $week").let { r -> update(r.id) { it.copy(durationMs = 3_000_000L) } }
        }
        val panel = "Voice note" // next to the record button, and nowhere else
        draw("phone-folder-after-scrolling", 630, 1290) {
            assertTrue(shows(panel) && !shows("Class K"))
            scrollTo("Class K")
            assertFalse(shows(panel))
            click("Class K")
            save("phone-folder-just-opened")
            assertTrue(shows(panel) && shows("All folders"), "the top of the folder")

            // The lists stay where they are for as long as someone comes back to them.
            scrollTo("Week 5")
            assertFalse(shows(panel))
            click("Week 5")
            assertEquals("Week 5", app.glaud.library.get(app.model.openRecording!!)?.title)
            app.model.back()
            settle()
            assertTrue(shows("Week 5") && !shows(panel), "still where it was")
            app.model.back()
            settle()
            assertTrue(shows("Class K") && !shows(panel), "still where it was")
        }
    }

    @Test
    fun recordingsAreMadeInFolders() {
        val lecture = addLecture()
        val library = app.glaud.library
        app.glaud.saveFolder(Folder("Biology 101", group = "3", terms = listOf("Siobhan Nguyen", "exergonic", "Michaelis-Menten constant")))
        app.glaud.saveFolder(Folder("Organic chemistry"))
        for (week in 1..3) library.create(RecordingKind.Class, Instant.parse("2026-09-01T09:00:00Z").plus(Duration.ofDays(7L * week)), library.folders.find("Biology 101")).let { r ->
            library.update(r.id) { it.copy(durationMs = 3_000_000L + week) }
        }
        draw("phone-folders", 630, 1290)
        app.glaud.move(lecture, library.folders.find("Biology 101"))
        assertEquals("Biology 101: Photosynthesis", library.get(lecture)?.title)

        app.model.openFolder = "Biology 101"
        draw("phone-folder", 630, 1290)
        app.startRecording(RecordingKind.Meeting, library.folders.find(app.model.openFolder))
        val id = runBlocking { withTimeout(30_000) { app.glaud.recorder.live.first { (it?.elapsedMs ?: 0) > 1_200 } } }!!.id
        assertEquals("Biology 101 meeting", library.get(id)?.title)
        draw("phone-folder-running", 630, 1290)
        app.glaud.recorder.stop()

        app.model.open(lecture)
        draw("phone-new-terms", 630, 1290)
        draw("computer-folder", 1680, 1110)
        val steps = generateSequence { if (app.model.canGoBack) app.model.back().let { app.model.openRecording to app.model.openFolder } else null }.toList()
        assertEquals(listOf(null to "Biology 101", null to null), steps)

        app.model.naming = AppModel.Naming(library.create(RecordingKind.Class).id) {}
        draw("phone-asks-for-a-name", 630, 1290)
        draw("computer-asks-which-folder", 1680, 1110)
    }
}
