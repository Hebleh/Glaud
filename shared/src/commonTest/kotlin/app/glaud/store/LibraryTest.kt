package app.glaud.store

import app.glaud.Segment
import app.glaud.Speaker
import app.glaud.Transcript
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        assertEquals("Dr. Lee", Library(root).voices.value.single().name)
        library.nameSpeaker(id, 0, "")
        assertNull(library.transcript(id)?.speakers?.single()?.name)
    }

    @Test
    fun rejectsIdsThatEscapeTheFolder() {
        assertFailsWith<IllegalArgumentException> { Library(root).audioFile("../../secrets") }
    }
}
