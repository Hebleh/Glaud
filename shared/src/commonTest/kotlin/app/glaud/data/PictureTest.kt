package app.glaud.data

import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.OggOpusWriter
import app.glaud.store.Library
import app.glaud.store.suggestNames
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
    private fun recording(durationMs: Long?, vararg clock: ClockPoint) = Recording("20260901-090000-abcd", "Biology", RecordingKind.Class, start, durationMs, clock = clock.toList())

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun findsTheMomentAroundPausesAndGaps() {
        // Recorded for ten minutes, paused for five, and recorded for another ten.
        val paused = recording(1_200_000, ClockPoint(0, start), ClockPoint(600_000, start + 900_000))
        fun at(minutes: Double) = paused.positionOf(start + (minutes * 60_000).toLong()) / 60_000.0
        assertEquals(listOf(0.0, 4.0, 10.0, 10.0, 10.0, 15.0, 20.0, 20.0), listOf(-3.0, 4.0, 10.0, 12.5, 15.0, 20.0, 25.0, 60.0).map(::at))
        fun away(minutes: Double) = paused.distanceTo(start + (minutes * 60_000).toLong()) / 60_000.0
        assertEquals(listOf(3.0, 0.0, 0.0, 0.0, 35.0), listOf(-3.0, 0.0, 12.5, 25.0, 60.0).map(::away))
    }

    @Test
    fun aRunningRecordingEndsNow() {
        val running = recording(null, ClockPoint(0, start))
        assertEquals(60_000, running.positionOf(start + 61_000, lengthMs = 60_000))
        assertEquals(0, running.distanceTo(start + 3_600_000))
        val resumed = recording(null, ClockPoint(0, start), ClockPoint(600_000, start + 4_200_000)) // after an hour of pause
        assertEquals(0, resumed.distanceTo(start + 1_800_000), "in the pause")
    }

    @Test
    fun olderRecordingsKnowEnough() {
        val old = recording(1_200_000).copy(gaps = listOf(Gap(900_000, 60_000), Gap(600_000, 300_000)))
        assertEquals(300_000, old.positionOf(start + 300_000))
        assertEquals(600_000, old.positionOf(start + 700_000), "in the gap")
        assertEquals(660_000, old.positionOf(start + 960_000))
        assertEquals(1_000_000, old.positionOf(start + 1_360_000), "after both gaps")
        // Started by an older version, and continued by this one an hour later.
        val continued = old.copy(durationMs = 1_800_000, clock = listOf(ClockPoint(1_200_000, start + 7_200_000)))
        assertEquals(300_000, continued.positionOf(start + 300_000))
        assertEquals(1_260_000, continued.positionOf(start + 7_260_000))
    }

    @Test
    fun nobodyKnowsWhenImportedAudioWasMade() {
        val imported = recording(1_200_000).copy(imported = true)
        assertEquals(Long.MAX_VALUE, imported.distanceTo(start + 60_000), "it only came here at that time")
        assertEquals(0, imported.positionOf(start + 60_000))
        val continued = imported.copy(durationMs = 1_800_000, clock = listOf(ClockPoint(1_200_000, start + 7_200_000)))
        assertEquals(0, continued.distanceTo(start + 7_260_000))
        assertEquals(1_260_000, continued.positionOf(start + 7_260_000))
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

    @Test
    fun suggestsTheNameOfTheSameClass() {
        fun at(day: Int, hour: Int, minute: Int, title: String?, kind: RecordingKind = RecordingKind.Class): Recording {
            val time = LocalDateTime.of(2026, 9, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant()
            return Recording("202609%02d-%02d%02d00-abcd".format(day, hour, minute), title ?: Library.defaultTitle(kind, time), kind, time.toEpochMilli())
        }
        val now = at(15, 9, 2, null)
        val all = listOf(
            at(14, 9, 0, "Physics"), at(8, 8, 58, "Biology 101"), at(8, 14, 0, "Chemistry"), at(1, 9, 0, "Biology 101"), at(14, 16, 0, "Budget", RecordingKind.Meeting),
            at(13, 9, 0, null), now,
        )
        assertEquals(listOf("Biology 101", "Physics", "Chemistry", "Budget"), suggestNames(now, all))
        assertEquals(listOf("Biology 101"), suggestNames(now, all, count = 1))
        assertTrue(now.isUnnamed && now.copy(title = "Recovered, ${now.title}").isUnnamed && !all[0].isUnnamed)
        assertEquals("Biology 101, 8 Sep 2026", all[1].fileName)
        assertEquals("Class, Tue 15 Sep, 09:02", now.fileName, "says when it was already")
    }

    @Test
    fun fileNamesKeepWholeShortTitles() {
        val longTitle = "a".repeat(70)
        val long = recording(null).copy(title = longTitle)
        assertEquals(longTitle, long.title)
        assertTrue(long.fileName.startsWith("a".repeat(60)))
        assertFalse(long.fileName.startsWith("a".repeat(61)))

        val emoji = recording(null).copy(title = "a".repeat(59) + "😀")
        val short = emoji.fileName.substringBefore(", ")
        assertTrue(short.length <= 60)
        assertFalse(short.last().code in 0xD800..0xDBFF)
        assertFalse(short.endsWith(' '))
    }
}
