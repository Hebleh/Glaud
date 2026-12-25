package app.glaud.picture

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What a camera writes into a picture: a list of [main] tags, and one that belongs to the camera. */
internal fun exif(order: ByteOrder, main: Map<Int, String> = emptyMap(), camera: Map<Int, String> = emptyMap()): ByteArray {
    val out = ByteBuffer.allocate(2_000).order(order)
    out.put((if (order == ByteOrder.LITTLE_ENDIAN) "II" else "MM").encodeToByteArray()).putShort(42).putInt(8)
    var text = 600
    fun list(at: Int, tags: Map<Int, String>, link: Int?) {
        out.position(at).putShort((tags.size + if (link == null) 0 else 1).toShort())
        for ((tag, value) in tags) {
            out.putShort(tag.toShort()).putShort(2).putInt(value.length + 1).putInt(text)
            for ((i, letter) in value.withIndex()) out.put(text + i, letter.code.toByte())
            text += value.length + 1
        }
        if (link != null) out.putShort(0x8769.toShort()).putShort(4).putInt(1).putInt(link)
        out.putInt(0)
    }
    list(8, main, link = 300)
    list(300, camera, link = null)
    return out.array().copyOf(text)
}

class PictureTimeTest {
    private val here = ZoneId.of("Asia/Singapore")
    private val taken = Instant.parse("2026-12-25T06:05:33Z").toEpochMilli() // 14:05:33 here
    private val filler = ByteArray(5_000) { (it % 251).toByte() }

    private fun timeOf(vararg parts: Any, name: String = "photo.jpg"): Long? {
        val content = ByteArrayOutputStream().apply { for (part in parts) write(if (part is String) part.toByteArray(Charsets.ISO_8859_1) else part as ByteArray) }
        return timeOfPicture(content.toByteArray(), name, here)
    }

    @Test
    fun readsWhatTheCameraWrote() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val plain = exif(order, mapOf(0x010F to "Maker", 0x0132 to "2026:12:26 00:00:00"), mapOf(0x9003 to "2026:12:25 14:05:33"))
            assertEquals(taken, timeOf("\u00ff\u00d8\u00ff\u00e1..Exif\u0000\u0000", plain, filler), "JPEG")
            assertEquals(taken, timeOf("\u0089PNG", filler, "eXIf", plain), "PNG")
            assertEquals(taken, timeOf("RIFF....WEBP", filler, "EXIF\u0001\u0002\u0003\u0004", plain), "WebP")
            assertEquals(taken, timeOf("ftypheic infe....Exif\u0000", filler, "\u0000\u0000\u0000\u0006Exif\u0000\u0000", plain, filler), "HEIC")
            // Taken abroad, by a camera that knows it.
            val abroad = exif(order, camera = mapOf(0x9003 to "2026:12:25 01:05:33", 0x9011 to "-05:00"))
            assertEquals(taken, timeOf("Exif\u0000\u0000", abroad))
            assertEquals(taken, timeOf("Exif\u0000\u0000", exif(order, mapOf(0x0132 to "2026:12:25 14:05:33"))), "an edited picture")
        }
    }

    @Test
    fun readsTheNewerFormat() {
        assertEquals(taken, timeOf("...<x:xmpmeta xmlns:exif=\"\"><rdf:Description exif:DateTimeOriginal=\"2026-12-25T14:05:33\"/></x:xmpmeta>", filler))
        assertEquals(taken, timeOf("<x:xmpmeta><photoshop:DateCreated>2026-12-25T07:05:33+01:00</photoshop:DateCreated></x:xmpmeta>"))
    }

    @Test
    fun readsTheNameOfAScreenshot() {
        for (name in listOf(
            "Screenshot 2026-12-25 at 14.05.33.png", "Screenshot 2026-12-25 at 2.05.33\u202fPM.png", "Screenshot 2026-12-25 at 2.05.33 pm.png",
            "Bildschirmfoto 2026-12-25 um 14.05.33.png", "Screenshot 2026-12-25 140533.png", "Screenshot_2026-12-25-14-05-33-12_40deb401b9ffe8e1df2f1cc5ba480b12.jpg",
            "Screenshot_20261225_140533_Chrome.jpg", "IMG20261225140533.jpg", "IMG_20261225_140533_123.jpg", "20261225_140533.jpg", "WhatsApp Image 2026-12-25 at 14.05.33.jpeg",
        )) assertEquals(taken, timeOf(filler, name = name), name)
        assertEquals(taken - 12 * 3_600_000, timeOf(filler, name = "Screenshot 2026-12-25 at 2.05.33 AM.png"))
        assertEquals(Instant.parse("2026-12-24T16:05:33Z").toEpochMilli(), timeOf(filler, name = "Screenshot 2026-12-25 at 12.05.33 AM.png"))
    }

    @Test
    fun doesNotGuess() {
        for (name in listOf(
            "photo.jpg", "IMG_1234.HEIC", "1766642733123.jpg", "IMG-20261225-WA0001.jpg", "20261399_140533.jpg", "\u622a\u5c4f2026-12-25 \u4e0b\u53482.05.33.png", "",
        )) assertNull(timeOf(filler, name = name), name)
        assertNull(timeOf("Exif\u0000\u0000", exif(ByteOrder.BIG_ENDIAN, camera = mapOf(0x9003 to "0000:00:00 00:00:00"))))
        // Cut off or damaged somewhere, it must not crash either.
        val whole = "Exif\u0000\u0000".encodeToByteArray() + exif(ByteOrder.LITTLE_ENDIAN, camera = mapOf(0x9003 to "2026:12:25 14:05:33"))
        for (length in 0..whole.size step 7) timeOf(whole.copyOf(length))
        for (at in whole.indices step 3) timeOf(whole.copyOf().also { it[at] = -1 })
    }
}
