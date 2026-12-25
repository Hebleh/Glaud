package app.glaud.picture

import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * When a picture was taken: what the camera wrote into it, or else what its name says, such as
 * `Screenshot 2026-12-25 at 2.05.33 PM.png`. Null if neither says so. Cameras rarely mention the time zone, so it is this
 * device's.
 */
fun timeOfPicture(content: ByteArray, name: String, zone: ZoneId = ZoneId.systemDefault()): Long? =
    sequenceOf(::timeInExif, ::timeInXmp).firstNotNullOfOrNull { find -> runCatching { find(content, zone) }.getOrNull() }
        ?: runCatching { timeInName(name, zone) }.getOrNull()

/** Reads the part that JPEG, PNG, WebP and HEIC have in common. Each of them only wraps it differently, after the word "Exif". */
private fun timeInExif(content: ByteArray, zone: ZoneId): Long? {
    for (i in 0..content.size - 20) {
        val first = content[i].toInt()
        if (first != 'E'.code && first != 'e'.code || !String(content, i, 4, Charsets.ISO_8859_1).equals("exif", ignoreCase = true)) continue
        val start = (i + 4..i + 14).firstOrNull { isTiff(content, it) } ?: continue
        val main = tags(content, start, long(content, start, 4))
        val camera = main[0x8769]?.let { tags(content, start, it.number) }.orEmpty()
        for ((time, offset) in listOf(0x9003 to 0x9011, 0x9004 to 0x9012)) { // when it was taken, or turned into a file
            camera[time]?.text()?.let { return parseExif(it, camera[offset]?.text() ?: camera[0x9010]?.text(), zone) }
        }
        main[0x0132]?.text()?.let { return parseExif(it, null, zone) }
    }
    return null
}

private fun parseExif(time: String, offset: String?, zone: ZoneId): Long {
    val local = LocalDateTime.parse(time, DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
    val given = offset?.let { runCatching { ZoneOffset.of(it) }.getOrNull() }
    return (if (given != null) local.toInstant(given) else local.atZone(zone).toInstant()).toEpochMilli()
}

private fun isTiff(content: ByteArray, at: Int): Boolean = at + 8 <= content.size &&
    String(content, at, 4, Charsets.ISO_8859_1).let { it == "II*\u0000" || it == "MM\u0000*" }

private fun isLittleEndian(content: ByteArray, start: Int) = content[start] == 'I'.code.toByte()

private fun short(content: ByteArray, start: Int, at: Int): Int {
    val a = content[start + at].toInt() and 0xff
    val b = content[start + at + 1].toInt() and 0xff
    return if (isLittleEndian(content, start)) b shl 8 or a else a shl 8 or b
}

private fun long(content: ByteArray, start: Int, at: Int): Int {
    val a = short(content, start, at)
    val b = short(content, start, at + 2)
    return if (isLittleEndian(content, start)) b shl 16 or a else a shl 16 or b
}

private class Tag(private val content: ByteArray, private val start: Int, private val at: Int) {
    private val count get() = long(content, start, at + 4)
    val number get() = long(content, start, at + 8)
    fun text(): String? = String(content, start + if (count <= 4) at + 8 else number, count, Charsets.ISO_8859_1).trim('\u0000', ' ').ifEmpty { null }
}

private fun tags(content: ByteArray, start: Int, at: Int): Map<Int, Tag> =
    (0 until short(content, start, at)).associate { short(content, start, at + 2 + it * 12) to Tag(content, start, at + 2 + it * 12) }

/** Some programs only write the newer format, which is plain text inside the file. */
private fun timeInXmp(content: ByteArray, zone: ZoneId): Long? {
    val text = String(content, Charsets.ISO_8859_1)
    val from = text.indexOf("<x:xmpmeta").takeIf { it >= 0 } ?: return null
    val given = Regex("(?:exif:DateTimeOriginal|photoshop:DateCreated|xmp:CreateDate)(?:=\"|>)([0-9T:.+Z-]{19,35})").find(text.substring(from).take(1 shl 16))
        ?.groupValues?.get(1) ?: return null
    return runCatching { OffsetDateTime.parse(given).toInstant() }.getOrElse { LocalDateTime.parse(given.take(19)).atZone(zone).toInstant() }.toEpochMilli()
}

/** Gives up on other alphabets between the date and the time, because that is where Chinese says whether it is morning. */
private val NAME_TIME = Regex("(?<!\\d)(20\\d\\d)[-_.]?(\\d\\d)[-_.]?(\\d\\d)[^\\d\\u0080-\\uffff]{0,4}?(\\d{1,2})[-_.:]?(\\d\\d)[-_.:]?(\\d\\d)(?:\\D?([ap])\\.?m)?", RegexOption.IGNORE_CASE)

private fun timeInName(name: String, zone: ZoneId): Long? {
    val parts = NAME_TIME.find(name)?.groupValues ?: return null
    val (year, month, day, hour, minute) = parts.drop(1).take(5).map { it.toInt() }
    val hours = when (parts[7].lowercase()) {
        "a" -> hour % 12
        "p" -> hour % 12 + 12
        else -> hour
    }
    return LocalDateTime.of(year, month, day, hours, minute, parts[6].toInt()).atZone(zone).toInstant().toEpochMilli()
}
