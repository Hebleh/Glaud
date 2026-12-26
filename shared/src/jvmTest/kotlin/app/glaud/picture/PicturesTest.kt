package app.glaud.picture

import androidx.compose.ui.graphics.toPixelMap
import app.glaud.audio.CaptureHelper
import app.glaud.audio.PcmSink
import app.glaud.audio.PcmSource
import app.glaud.audio.Player
import app.glaud.data.ClockPoint
import app.glaud.data.Picture
import app.glaud.data.RecordingKind
import app.glaud.recording.Recorder
import app.glaud.store.Library
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.zip.CRC32
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.impl.Stats
import org.junit.Assume.assumeTrue

/** Real pictures, from the file that someone pastes to the files that a chat app gets. */
class PicturesTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val library = Library(root)
    private val scope = CoroutineScope(Dispatchers.Default)
    private val recorder = Recorder(library, scope) {}
    private val placer = PicturePlacer(library, recorder, Player { object : PcmSink { override fun write(samples: ShortArray) = Unit; override fun close() = Unit } })

    @AfterTest
    fun cleanUp() {
        recorder.stop()
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    /** Left half red, right half [right]. */
    private fun picture(width: Int, height: Int, right: Color = Color.BLUE, format: String = "png", noisy: Boolean = false): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until width) for (y in 0 until height) image.setRGB(x, y, if (noisy) Random.nextInt() else (if (x < width / 2) Color.RED else right).rgb)
        return ByteArrayOutputStream().also { ImageIO.write(image, format, it) }.toByteArray()
    }

    private fun transparentPicture(opaque: Boolean = false): ByteArray {
        val image = BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until 20) for (y in 0 until 20) {
            val color = if (opaque) (if (x < 10) Color.RED else Color.BLUE) else Color(0, 0, 0, 0)
            image.setRGB(x, y, color.rgb)
        }
        if (!opaque) image.setRGB(10, 10, Color.BLACK.rgb)
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun lecture(title: String, start: Instant, minutes: Long): String {
        val id = library.create(RecordingKind.Class, start, title = title).id
        library.update(id) { it.copy(durationMs = minutes * 60_000, clock = listOf(ClockPoint(0, start.toEpochMilli()))) }
        return id
    }

    private val nine = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(48 * 3_600)
    private fun screenshot(at: Instant) = "Screenshot ${DateTimeFormatter.ofPattern("yyyy-MM-dd 'at' HH.mm.ss").withZone(ZoneId.systemDefault()).format(at)}.png"
    private fun taken(at: Instant?, seed: Int = 0) = { NewPicture(at?.let(::screenshot) ?: "picture.png", null, picture(20, 10, Color(seed))) }

    @Test
    fun largePicturesGetSmallerAndTheRightWayUp() {
        val photo = picture(4_000, 3_000, format = "jpg")
        val ready = assertNotNull(preparePicture(photo))
        val small = assertNotNull(decodePicture(ready.content, 10_000))
        assertEquals("jpg" to (2_560 to 1_920), ready.extension to (small.width to small.height))

        // A phone held upright stores the picture lying on its side, with a note to turn it. Glaud has to follow the note.
        val note = exifTurned()
        val turned = photo.copyOf(2) + byteArrayOf(-1, 0xE1.toByte(), ((note.size + 2) shr 8).toByte(), (note.size + 2).toByte()) + note + photo.drop(2)
        val upright = assertNotNull(decodePicture(turned, 400))
        assertEquals(300 to 400, upright.width to upright.height)
        val pixels = upright.toPixelMap()
        assertTrue(pixels[150, 20].red > 0.8f && pixels[150, 380].blue > 0.8f, "red was on the left, so now it is at the top")
        assertFalse("Exif" in String(preparePicture(turned)!!.content, Charsets.ISO_8859_1), "where and with what it was taken stays private")
    }

    /** Says that the picture has to be turned to the right. */
    private fun exifTurned() = "Exif\u0000\u0000MM\u0000*\u0000\u0000\u0000\u0008\u0000\u0001\u0001\u0012\u0000\u0003\u0000\u0000\u0000\u0001\u0000\u0006\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)

    @Test
    fun screenshotsStaySharp() {
        val small = picture(800, 600)
        assertEquals("png", preparePicture(small)?.extension)
        assertTrue(preparePicture(small)!!.content.contentEquals(small))
        assertEquals("jpg", preparePicture(picture(1_200, 900, noisy = true))?.extension, "too large as it is")

        fun part(name: String, content: String): ByteArray {
            val named = (name + content).encodeToByteArray()
            return ByteBuffer.allocate(named.size + 8).putInt(content.length).put(named).putInt(CRC32().apply { update(named) }.value.toInt()).array()
        }
        val start = small.copyOf(33) // up to the end of the first part, which has the size
        val telling = start + part("tEXt", "Comment\u0000Bedroom") + part("eXIf", "51.5 N") + part("pHYs", "123456789") + small.drop(33)
        assertTrue(preparePicture(telling)!!.content.contentEquals(start + part("pHYs", "123456789") + small.drop(33)), "where and with what it was made stays private")
        assertEquals(800, decodePicture(preparePicture(telling)!!.content, 2_000)?.width)
        assertTrue(preparePicture(small.copyOf(small.size - 12))?.extension != "png", "damaged")
        assertNull(preparePicture("not a picture".encodeToByteArray()))
        assertNull(preparePicture(ByteArray(0)))
    }

    @Test
    fun transparentScreenshotsGoOnWhite() {
        val ready = assertNotNull(preparePicture(transparentPicture()))
        assertEquals("png", ready.extension)
        val image = ImageIO.read(ByteArrayInputStream(ready.content))
        assertEquals(Color.WHITE.rgb, image.getRGB(0, 0))
        assertEquals(Color.BLACK.rgb, image.getRGB(10, 10))

        val opaque = transparentPicture(opaque = true)
        val opaqueReady = assertNotNull(preparePicture(opaque))
        val before = ImageIO.read(ByteArrayInputStream(opaque))
        val after = ImageIO.read(ByteArrayInputStream(opaqueReady.content))
        for (x in 0 until before.width) for (y in 0 until before.height) {
            assertEquals(before.getRGB(x, y), after.getRGB(x, y))
        }
    }

    /** Java does not see how much memory they take, so it would fill all of it before it cleans up. Skia keeps count. */
    @Test
    fun picturesAreFreedAtOnce() {
        val photo = picture(400, 300, format = "jpg")
        Stats.enabled = true
        try {
            assertNotNull(preparePicture(photo))
            assertNotNull(preparePicture(transparentPicture()))
            sheetOf(List(4) { decodePicture(photo, 100) }, side = 2)
            assertEquals(emptyMap(), Stats.allocated.filterValues { it > 0 } - "ColorSpace") // which is tiny
        } finally {
            Stats.enabled = false
        }
    }

    @Test
    fun readsPicturesOfAnIPhone() {
        assumeTrue(CaptureHelper.isMac)
        val png = File(root, "a.png").apply { writeBytes(picture(640, 480)) }
        val heic = File(root, "a.heic")
        assumeTrue(ProcessBuilder("sips", "-s", "format", "heic", png.path, "--out", heic.path).start().waitFor() == 0 && heic.length() > 0)
        assertEquals(640 to 480, assertNotNull(decodePicture(heic.readBytes(), 1_000)).let { it.width to it.height })
    }

    @Test
    fun findsTheRecordingByTheClock() {
        val biology = lecture("Biology", nine, 50)
        val physics = lecture("Physics", nine.plusSeconds(3_600), 50)
        val result = placer.add(listOf(taken(nine.plusSeconds(754))), open = physics)
        assertEquals("Added to Biology at 12:34.", result.message)
        assertEquals(biology, result.recordingId)
        assertEquals(754_000, library.get(biology)!!.pictures.single().atMs / 1_000 * 1_000)
        assertTrue(library.pictureFile(biology, library.get(biology)!!.pictures.single().file).length() > 0)

        assertEquals("That picture is in Biology already, at 12:34.", placer.add(listOf(taken(nine.plusSeconds(754))), open = null).message)
        assertEquals("Added to Biology at 13:20. One of the pictures was there already.", placer.add(listOf(taken(nine.plusSeconds(754)), taken(nine.plusSeconds(800), 9)), open = null).message)
        assertEquals(2, library.get(biology)!!.pictures.size)
        library.removePicture(biology, library.get(biology)!!.pictures.last().file)

        // In a pause of the one on the screen, another one was running.
        library.update(biology) { it.copy(durationMs = 3_600_000, clock = it.clock + ClockPoint(3_000_000, nine.plusSeconds(10_800).toEpochMilli())) }
        assertEquals(physics, placer.placeFor(nine.plusSeconds(3_700).toEpochMilli(), biology)?.recording?.id)
        assertEquals(biology, placer.placeFor(nine.plusSeconds(3_300).toEpochMilli(), null)?.recording?.id, "nothing else was running then")

        // Of two that ran at the same time, the one on the screen is meant.
        val other = lecture("Physics on the phone", nine.plusSeconds(3_600), 50)
        assertEquals(physics, placer.placeFor(nine.plusSeconds(3_700).toEpochMilli(), physics)?.recording?.id)
        assertEquals(other, placer.placeFor(nine.plusSeconds(3_700).toEpochMilli(), other)?.recording?.id)
    }

    @Test
    fun saysSoWhenItHasToGuess() {
        val id = lecture("Biology", nine, 50)
        assertContains(placer.add(listOf(taken(null)), open = id).message, "Added to Biology at 00:00. That is a guess")
        assertContains(placer.add(listOf(taken(nine.plusSeconds(20 * 3_600), 1)), open = id).message, "Added to Biology at 50:00. That is a guess")
        assertContains(placer.add(listOf(taken(nine.plusSeconds(52 * 60), 2)), open = null).message, "Added to Biology at 50:00. That is a guess", message = "just after the class")
        assertContains(placer.add(listOf(taken(nine.plusSeconds(20 * 3_600), 3)), open = null).message, "Nothing was being recorded on ")
        assertContains(placer.add(listOf(taken(null, 4)), open = null).message, "Nothing says when that picture was taken.")
        assertEquals(3, library.get(id)!!.pictures.size)

        val several = placer.add(
            listOf(taken(nine.plusSeconds(60), 5), taken(null, 6), { NewPicture("x.png", null, ByteArray(9)) }, { throw OutOfMemoryError("on purpose") }), open = id,
        )
        assertEquals(
            "Added 2 pictures to Biology. Check the place of 1 of them. Nothing was being recorded when they were taken, or nobody knows when that was. " +
                "2 pictures were left out. That is not a picture that Glaud can read.",
            several.message,
        )
    }

    @Test
    fun aRunningRecordingComesFirst() {
        val old = lecture("Biology", nine, 50)
        val source = object : PcmSource {
            override fun read(buffer: ShortArray): Int { Thread.sleep(20); return buffer.size }
            override fun close() = Unit
        }
        recorder.start(RecordingKind.Class) { source }
        val deadline = System.nanoTime() + 30_000_000_000
        while ((recorder.live.value?.elapsedMs ?: 0) < 3_000 || library.get(recorder.live.value!!.id)!!.clock.isEmpty()) check(System.nanoTime() < deadline).also { Thread.sleep(10) }
        val id = recorder.live.value!!.id
        // Pasted without any time, it belongs to this moment. So does one that was taken before anything was recorded.
        for (time in listOf(null, nine.minusSeconds(40 * 3_600).toEpochMilli())) {
            val place = assertNotNull(placer.placeFor(time, old))
            assertEquals(id, place.recording.id)
            assertTrue(place.atMs >= 3_000)
            assertEquals(time == null, place.fits)
        }
        assertEquals(id, placer.placeFor(System.currentTimeMillis(), old)?.recording?.id)
        assertEquals(old, placer.placeFor(nine.plusSeconds(60).toEpochMilli(), null)?.recording?.id, "yesterday's belongs to yesterday")
        // Had this one been started before that lecture, and continued now, the picture would still belong to the lecture.
        library.update(id) { it.copy(clock = listOf(ClockPoint(0, nine.minusSeconds(3_600).toEpochMilli())) + it.clock.last().copy(atMs = 1_000)) }
        fun placeAt(minutes: Long) = placer.placeFor(nine.plusSeconds(minutes * 60).toEpochMilli(), null)
        assertEquals(old, placeAt(1)?.recording?.id)
        assertEquals(listOf(id, 1_000L, true), placeAt(300).let { listOf(it?.recording?.id, it?.atMs, it?.fits) }, "nothing else was running in this pause")
        val saved = ArrayList<String>()
        placer.add(listOf { NewPicture("a.png", null, picture(20, 10)) { saved += "a" } }, open = null)
        recorder.stop()
        assertEquals(listOf("a"), saved)
        assertEquals(1, Library(root).get(id)?.pictures?.size, "the recording kept it when it ended")
    }

    @Test
    fun chatAppsGetNineFilesAtMost() {
        val id = lecture("Biology", nine, 50)
        assertNull(PicturesForChat(library, library.get(id)!!, 9).about)
        fun filesFor(count: Int): List<File> {
            while (library.get(id)!!.pictures.size < count) {
                val n = library.get(id)!!.pictures.size
                library.addPicture(id, picture(40, 30, if (n == 11) Color.GREEN else Color(n)), "png", atMs = n * 60_000L, takenAtMs = null)
            }
            val folder = File(root, "chat-$count").apply { mkdirs() }
            val pictures = PicturesForChat(library, library.get(id)!!, 9)
            assertEquals(count > 9, "in a row" in pictures.about!!)
            return pictures.writeTo(folder).also { files -> assertTrue(files.all { decodePicture(it.readBytes(), 5_000) != null }) }
        }
        assertEquals(listOf("Picture 1 at 00.00.png", "Picture 2 at 01.00.png"), filesFor(2).map { it.name })
        assertEquals(9, filesFor(9).size)
        assertEquals(listOf("Pictures 1 to 4.jpg", "Pictures 5 to 8.jpg", "Pictures 9 to 10.jpg"), filesFor(10).map { it.name })
        val many = filesFor(37)
        assertEquals(listOf("Pictures 1 to 9.jpg", "Pictures 10 to 18.jpg", "Pictures 19 to 27.jpg", "Pictures 28 to 36.jpg", "Picture 37 at 36.00.png"), many.map { it.name })
        // The 12th is the third in the first row of the second file. Its left half is red, and only its right half is green.
        val sheet = decodePicture(many[1].readBytes(), 2_560)!!.toPixelMap()
        assertTrue(sheet[2 * 853 + 10, 15].let { it.red > 0.8f && it.green < 0.2f } && sheet[2 * 853 + 30, 15].let { it.green > 0.8f && it.red < 0.2f }, "a picture is not where it should be")
        assertTrue(sheet[853 + 200, 853 + 200].let { it.red > 0.9f && it.green > 0.9f }, "white in between")
    }

    /** Such as one that got lost on its way from the phone. */
    @Test
    fun aMissingPictureHoldsUpNothing() {
        val id = lecture("Biology", nine, 50)
        repeat(3) { library.addPicture(id, picture(40, 30, Color(it)), "png", atMs = it * 60_000L, takenAtMs = null) }
        val recording = library.get(id)!!
        assertTrue(library.pictureFile(id, recording.pictures[1].file).delete())
        fun filesFor(maxFiles: Int) = PicturesForChat(library, recording, maxFiles).writeTo(File(root, "chat-$maxFiles").apply { mkdirs() }).map { it.name }
        assertEquals(listOf("Picture 1 at 00.00.png", "Picture 3 at 02.00.png"), filesFor(9))
        assertEquals(listOf("Pictures 1 to 3.jpg"), filesFor(1))
        assertNull(readForPdf(library.pictureFile(id, recording.pictures[1].file)))
    }

    @Test
    fun aRecordingThatIsStillArrivingDoesNotAttractPictures() {
        val id = library.create(RecordingKind.Class, nine, title = "Physics").id // its length is not known yet
        assertNull(placer.placeFor(nine.plusSeconds(10 * 3_600).toEpochMilli(), null))
        assertEquals(id, placer.placeFor(nine.plusSeconds(60).toEpochMilli(), id)?.recording?.id, "unless it is on the screen")
    }

    @Test
    fun aFullStorageOnlyCostsThePicture() {
        val id = lecture("Biology", nine, 50)
        File(root, "recordings/$id/pictures").writeText("in the way") // stands in for storage that refuses everything
        assertContains(placer.add(listOf(taken(nine.plusSeconds(60))), open = null).message, "Could not save that picture")
        assertTrue(library.get(id)!!.pictures.isEmpty())
    }
}
