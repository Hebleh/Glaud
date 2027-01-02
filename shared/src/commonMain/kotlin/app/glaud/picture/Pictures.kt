package app.glaud.picture

import androidx.compose.ui.graphics.ImageBitmap
import app.glaud.data.Picture
import app.glaud.data.Recording
import app.glaud.data.formatTimestamp
import app.glaud.prompt.pictureLabel
import app.glaud.store.Library
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.sqrt

/** Reads a picture the right way up and on white, with its longest side no longer than [maxSize]. Null if it is not one, or of an unknown kind. */
expect fun decodePicture(content: ByteArray, maxSize: Int): ImageBitmap?

/** Also null if there is no such file. It may still be on its way from the phone, and must not hold up a transcript. */
fun decodePicture(file: File, maxSize: Int): ImageBitmap? = if (file.exists()) decodePicture(file.readBytes(), maxSize) else null

/** Makes a JPEG of a picture, which cannot be used after that. A large one takes 20 MB, which must not pile up while something is being recorded. */
internal expect fun ImageBitmap.intoJpeg(): ByteArray

/** Makes a PNG of a picture, which cannot be used after that. */
internal expect fun ImageBitmap.intoPng(): ByteArray

/** A white JPEG with [pictures] next to each other, [side] in a row. The place of one that could not be read stays empty. They cannot be used after that. */
internal expect fun sheetOf(pictures: List<ImageBitmap?>, side: Int): ByteArray

internal class ReadyPicture(val content: ByteArray, val extension: String)

/** Longest side of a picture. More than chat apps look at, and enough to read a whiteboard from the last row. */
internal const val MAX_SIZE = 2560
private const val MAX_BYTES = 2 shl 20

/** Makes a picture small enough to send anywhere, and removes everything hidden in it, such as where it was taken. */
internal fun preparePicture(content: ByteArray): ReadyPicture? {
    val small = smallPng(content)
    if (small == null) return decodePicture(content, MAX_SIZE)?.let { ReadyPicture(it.intoJpeg(), "jpg") }
    if (!small.transparent) return ReadyPicture(small.content, "png")
    val picture = decodePicture(small.content, MAX_SIZE) ?: return null
    val png = picture.intoPng()
    if (png.size <= MAX_BYTES) return ReadyPicture(png, "png")
    return decodePicture(png, MAX_SIZE)?.let { ReadyPicture(it.intoJpeg(), "jpg") }
}

private class SmallPng(val content: ByteArray, val transparent: Boolean)

/** A screenshot stays as sharp as it is, because JPEG would blur its text. Null if this is not one, or a damaged or large one. */
private fun smallPng(content: ByteArray): SmallPng? {
    if (content.size !in 24..MAX_BYTES || !String(content, 0, 8, Charsets.ISO_8859_1).startsWith("\u0089PNG")) return null
    val file = ByteBuffer.wrap(content)
    var transparent = content.size > 25 && (content[25].toInt() == 4 || content[25].toInt() == 6)
    if (maxOf(file.getInt(16), file.getInt(20)) > MAX_SIZE) return null
    val kept = ByteArrayOutputStream(content.size)
    kept.write(content, 0, 8)
    var at = 8
    while (at + 12 <= content.size) { // each part has its length, its name, what is in it, and a checksum
        val size = file.getInt(at) + 12
        if (size !in 12..content.size - at) return null
        val name = String(content, at + 4, 4, Charsets.ISO_8859_1)
        if (name == "tRNS") transparent = true
        if (name[0].isUpperCase() || name in PNG_LOOKS) kept.write(content, at, size)
        if (name == "IEND") return SmallPng(kept.toByteArray(), transparent)
        at += size
    }
    return null
}

/** The optional parts of a PNG that change what it looks like. The others can say where and with what it was made. */
private val PNG_LOOKS = setOf("tRNS", "gAMA", "cHRM", "sRGB", "iCCP", "cICP", "sBIT", "pHYs")

/** What a picture is called outside of Glaud. Starts like in the transcript, so that a chat app can match them. */
fun Recording.nameOf(picture: Picture): String =
    "${pictureLabel(pictures.indexOf(picture) + 1)} at ${formatTimestamp(picture.atMs).replace(':', '.')}.${picture.file.substringAfterLast('.')}"

/** The pictures of a recording as files for a chat app. With more than [maxFiles] of them, several share a file. */
class PicturesForChat(private val library: Library, private val recording: Recording, maxFiles: Int) {
    private val count = recording.pictures.size
    /** How many are next to each other in a file, and how many rows it has at most. */
    private val side = ceil(sqrt(ceil(count / maxFiles.toDouble()))).toInt()

    /** What the chat app has to know about them, or null if there are none. */
    val about: String? = when (side) {
        0 -> null
        1 -> ABOUT
        else -> "$ABOUT Each file shows up to ${side * side} of them, $side in a row, and its name says which."
    }

    /** The pictures as they are, in their order. */
    val originals: List<File> get() = recording.pictures.map(::original)
    private fun original(picture: Picture) = library.pictureFile(recording.id, picture.file)

    fun writeTo(folder: File): List<File> {
        fun copy(picture: Picture) = original(picture).takeIf { it.exists() }?.copyTo(File(folder, recording.nameOf(picture)), overwrite = true)
        if (side <= 1) return recording.pictures.mapNotNull(::copy)
        return recording.pictures.chunked(side * side).mapIndexedNotNull { index, some ->
            val first = index * side * side + 1
            if (some.size == 1) return@mapIndexedNotNull copy(some.single()) // the last one, which needs no sheet of its own
            File(folder, "Pictures $first to ${first + some.size - 1}.jpg").apply { writeBytes(sheetOf(some.map { decodePicture(original(it), MAX_SIZE / side - 16) }, side)) }
        }
    }

    companion object {
        /** For a single file that has them in it. */
        const val IN_PLACE = "The pictures in this file are photos and screenshots that I took of the board, the slides or the screen, each right after the line where I took it."
        private const val ABOUT = "The attached pictures are photos and screenshots that I took of the board, the slides or the screen, in the order of their numbers."
    }
}
