package app.glaud.picture

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import app.glaud.audio.CaptureHelper
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect

// Java does not see how much memory pictures take, and would let gigabytes of them pile up. So all of them are closed by hand.

actual fun decodePicture(content: ByteArray, maxSize: Int): ImageBitmap? {
    val image = decode(content) ?: decode(convertOnMac(content) ?: return null) ?: return null
    return image.use {
        val scale = min(1f, maxSize.toFloat() / max(image.width, image.height))
        val width = max(1, (image.width * scale).roundToInt())
        val height = max(1, (image.height * scale).roundToInt())
        draw(width, height) { canvas ->
            canvas.drawImageRect(
                image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(width.toFloat(), height.toFloat()),
                FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true,
            )
        }.asComposeImageBitmap()
    }
}

/** On white. */
private fun draw(width: Int, height: Int, content: (Canvas) -> Unit): Bitmap {
    val result = Bitmap()
    check(result.allocN32Pixels(width, height)) { "Not enough memory for a picture" }
    Canvas(result).use {
        it.clear(Color.WHITE)
        content(it)
    }
    return result.setImmutable() // so that nothing has to copy it
}

private fun decode(content: ByteArray): Image? = runCatching { Image.makeFromEncoded(content) }.getOrNull()

/** Every Mac can read HEIC, the format of iPhones, but only through its own programs. */
private fun convertOnMac(content: ByteArray): ByteArray? {
    if (!CaptureHelper.isMac) return null
    val from = File.createTempFile("glaud", ".picture")
    val to = File.createTempFile("glaud", ".jpg")
    try {
        from.writeBytes(content)
        val process = ProcessBuilder("sips", "-s", "format", "jpeg", from.path, "--out", to.path)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        return if (process.waitFor() == 0) to.readBytes() else null
    } finally {
        from.delete()
        to.delete()
    }
}

internal actual fun ImageBitmap.intoJpeg(): ByteArray = asSkiaBitmap().use { bitmap ->
    Image.makeFromBitmap(bitmap).use { image -> image.encodeToData(EncodedImageFormat.JPEG, 85)!!.use { it.bytes } }
}

internal actual fun ImageBitmap.intoPng(): ByteArray = asSkiaBitmap().use { bitmap ->
    Image.makeFromBitmap(bitmap).use { image -> image.encodeToData(EncodedImageFormat.PNG, 100)!!.use { it.bytes } }
}

internal actual fun sheetOf(pictures: List<ImageBitmap?>, side: Int): ByteArray {
    val cell = MAX_SIZE / side
    return draw(MAX_SIZE, (pictures.size + side - 1) / side * cell) { sheet ->
        pictures.forEachIndexed { index, picture ->
            picture?.asSkiaBitmap()?.use { bitmap ->
                Image.makeFromBitmap(bitmap).use { sheet.drawImage(it, (index % side * cell).toFloat(), (index / side * cell).toFloat()) }
            }
        }
    }.asComposeImageBitmap().intoJpeg()
}
