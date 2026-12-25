package app.glaud.picture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/** Never holds the whole photo in memory, because the recording runs in the same app. */
actual fun decodePicture(content: ByteArray, maxSize: Int): ImageBitmap? = try {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(content))) { decoder, info, _ ->
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > maxSize) decoder.setTargetSize(maxOf(1, info.size.width * maxSize / longest), maxOf(1, info.size.height * maxSize / longest))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }.let(::onWhite).asImageBitmap()
} catch (_: IOException) {
    null
}

private fun onWhite(picture: Bitmap): Bitmap {
    if (!picture.hasAlpha()) return picture
    val result = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
    Canvas(result).apply { drawColor(Color.WHITE); drawBitmap(picture, 0f, 0f, null) }
    return result
}

internal actual fun ImageBitmap.toJpeg(): ByteArray = asAndroidBitmap().toJpeg()

private fun Bitmap.toJpeg(): ByteArray = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()

internal actual fun sheetOf(pictures: List<ImageBitmap?>, side: Int): ByteArray {
    val cell = MAX_SIZE / side
    val sheet = Bitmap.createBitmap(MAX_SIZE, (pictures.size + side - 1) / side * cell, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(sheet).apply { drawColor(Color.WHITE) }
    pictures.forEachIndexed { index, picture ->
        if (picture != null) canvas.drawBitmap(picture.asAndroidBitmap(), (index % side * cell).toFloat(), (index / side * cell).toFloat(), null)
    }
    return sheet.toJpeg()
}
