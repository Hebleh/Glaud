package app.glaud.store

import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.defaultTitle
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PictureTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val start = 1_000_000_000_000

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun keepsPicturesWithTheRecording() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        val late = library.addPicture(id, byteArrayOf(1, 2, 3), "jpg", atMs = 60_000, takenAtMs = start)
        val early = library.addPicture(id, byteArrayOf(4, 5), "png", atMs = 5_000, takenAtMs = null)
        assertEquals(late, library.addPicture(id, byteArrayOf(1, 2, 3), "jpg", atMs = 1, takenAtMs = null), "the same picture again")
        val reopened = Library(root)
        assertEquals(listOf(early, late), reopened.get(id)?.pictures, "in the order of the recording")
        assertContentEquals(byteArrayOf(4, 5), reopened.pictureFile(id, early.file).readBytes())
        reopened.movePicture(id, early.file, 90_000)
        assertEquals(listOf(late.file to 60_000L, early.file to 90_000L), reopened.get(id)?.pictures?.map { it.file to it.atMs })
        reopened.removePicture(id, late.file)
        assertEquals(listOf(early.file), reopened.get(id)?.pictures?.map { it.file })
        assertFalse(reopened.pictureFile(id, late.file).exists())
        reopened.delete(id)
        reopened.restore(id)
        assertTrue(reopened.pictureFile(id, early.file).exists())
    }

    @Test
    fun pictureIsRemovedWhenDetailsCannotBeSaved() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        val temporary = File(root, "recordings/$id/recording.json.tmp")
        temporary.mkdirs()
        assertFailsWith<java.io.IOException> {
            library.addPicture(id, byteArrayOf(1), "jpg", atMs = 0, takenAtMs = null)
        }
        assertTrue(File(root, "recordings/$id/pictures").list().orEmpty().isEmpty())
        assertTrue(temporary.delete())
        val picture = library.addPicture(id, byteArrayOf(2), "jpg", atMs = 1_000, takenAtMs = null)
        assertTrue(library.pictureFile(id, picture.file).exists())
    }

    @Test
    fun picturesSurviveDamagedDetails() {
        val library = Library(root)
        val zone = ZoneId.systemDefault()
        val begin = LocalDateTime.of(2026, 9, 1, 9, 0).atZone(zone).toInstant()
        val id = library.create(RecordingKind.Class, begin).id
        app.glaud.audio.OggOpusWriter(library.audioFile(id)).use { it.write(ShortArray(app.glaud.audio.SAMPLE_RATE * 5)) }
        val picture = library.addPicture(id, byteArrayOf(1), "jpg", atMs = 3_000, takenAtMs = begin.toEpochMilli() + 3_000)
        File(root, "recordings/$id/recording.json").writeText("{ damaged")
        assertEquals(listOf(picture), Library(root).get(id)?.pictures)
    }

    @Test
    fun namesOfFilesCannotLeadElsewhere() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        for (name in listOf("../recording.json", "20260901-090000-abcd.exe", "20260901-090000-abcd.jpg/../../x", "")) {
            assertFailsWith<IllegalArgumentException> { library.pictureFile(id, name) }
        }
        library.delete(id)
        assertFailsWith<java.io.IOException>("nobody brings a deleted recording back") { library.addPicture(id, byteArrayOf(1), "jpg", 0, null) }
        assertTrue(library.items.value.isEmpty() && !File(root, "recordings/$id").exists())
    }
}
