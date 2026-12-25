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
    picture.recycle()
    return result
}

internal actual fun ImageBitmap.intoJpeg(): ByteArray = asAndroidBitmap().intoJpeg()

internal actual fun ImageBitmap.intoPng(): ByteArray = asAndroidBitmap().intoPng()

private fun Bitmap.intoPng(): ByteArray {
    val png = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.PNG, 100, png)
    recycle()
    return png.toByteArray()
}

private fun Bitmap.intoJpeg(): ByteArray {
    val jpeg = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.JPEG, 85, jpeg)
    recycle()
    return jpeg.toByteArray()
}

internal actual fun sheetOf(pictures: List<ImageBitmap?>, side: Int): ByteArray {
    val cell = MAX_SIZE / side
    val sheet = Bitmap.createBitmap(MAX_SIZE, (pictures.size + side - 1) / side * cell, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(sheet).apply { drawColor(Color.WHITE) }
    pictures.forEachIndexed { index, picture ->
        val bitmap = picture?.asAndroidBitmap() ?: return@forEachIndexed
        canvas.drawBitmap(bitmap, (index % side * cell).toFloat(), (index / side * cell).toFloat(), null)
        bitmap.recycle()
    }
    return sheet.intoJpeg()
}
