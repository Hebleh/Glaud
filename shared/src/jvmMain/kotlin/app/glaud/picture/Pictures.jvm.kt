package app.glaud.picture

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.glaud.audio.CaptureHelper
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface

actual fun decodePicture(content: ByteArray, maxSize: Int): ImageBitmap? {
    val image = decode(content) ?: decode(convertOnMac(content) ?: return null) ?: return null
    val scale = min(1f, maxSize.toFloat() / max(image.width, image.height))
    val width = max(1, (image.width * scale).roundToInt())
    val height = max(1, (image.height * scale).roundToInt())
    val surface = Surface.makeRasterN32Premul(width, height)
    surface.canvas.clear(Color.WHITE)
    surface.canvas.drawImageRect(
        image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(width.toFloat(), height.toFloat()),
        FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true,
    )
    return surface.makeImageSnapshot().toComposeImageBitmap()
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

internal actual fun ImageBitmap.toJpeg(): ByteArray = Image.makeFromBitmap(asSkiaBitmap()).toJpeg()

private fun Image.toJpeg(): ByteArray = encodeToData(EncodedImageFormat.JPEG, 85)!!.bytes

internal actual fun sheetOf(pictures: List<ImageBitmap?>, side: Int): ByteArray {
    val cell = MAX_SIZE / side
    val sheet = Surface.makeRasterN32Premul(MAX_SIZE, (pictures.size + side - 1) / side * cell)
    sheet.canvas.clear(Color.WHITE)
    pictures.forEachIndexed { index, picture ->
        if (picture != null) sheet.canvas.drawImage(Image.makeFromBitmap(picture.asSkiaBitmap()), (index % side * cell).toFloat(), (index / side * cell).toFloat())
    }
    return sheet.makeImageSnapshot().toJpeg()
}
