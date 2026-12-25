package app.glaud

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.asAndroidBitmap
import app.glaud.picture.decodePicture
import app.glaud.prompt.pictureIn
import java.io.File
import kotlin.math.min

/** A4 paper, in points. */
private const val WIDTH = 595
private const val HEIGHT = 842
private const val MARGIN = 42f
private const val LINE_GAP = 3f

/**
 * Android's own font. The ones that phone makers put in its place can fall apart in a PDF: apps that read it saw a space
 * in the middle of words. Letters that it does not have come from the phone's other fonts.
 */
private val PLAIN: Typeface by lazy {
    listOf("RobotoStatic-Regular", "Roboto-Regular").map { File("/system/fonts/$it.ttf") }.filter { it.exists() }
        .firstNotNullOfOrNull { runCatching { Typeface.createFromFile(it) }.getOrNull() } ?: Typeface.SANS_SERIF
}

/**
 * Puts [text] into a PDF, and each of the [pictures] right below the line where it belongs. Some chat apps take one file
 * and nothing else, and people can read it too.
 */
internal fun writePdf(text: String, pictures: List<File>, target: File) {
    val document = PdfDocument()
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        textSize = 10.5f
        color = Color.BLACK
        typeface = PLAIN
        hinting = Paint.HINTING_OFF
        // Apps that read the text lose joined letters, such as fi, and see a space where letters move closer together.
        fontFeatureSettings = "'liga' 0, 'clig' 0, 'dlig' 0, 'calt' 0, 'kern' 0"
    }
    val width = WIDTH - 2 * MARGIN
    var page: PdfDocument.Page? = null
    var pages = 0
    var y = 0f

    /** The page to draw on, a new one if there are not [height] points left on this one. */
    fun canvasFor(height: Float): Canvas {
        page?.takeIf { y + height <= HEIGHT - MARGIN }?.let { return it.canvas }
        page?.let(document::finishPage)
        y = MARGIN
        return document.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++pages).create()).also { page = it }.canvas
    }

    try {
        for (line in text.lines()) {
            val layout = StaticLayout.Builder.obtain(line, 0, line.length, paint, width.toInt()).build()
            val picture = pictureIn(line)?.let { pictures.getOrNull(it - 1) }?.let { decodePicture(it.readBytes(), sizeFor(pictures.size)) }?.asAndroidBitmap()
            val scale = if (picture == null) 0f else min(width / picture.width, HEIGHT * 0.45f / picture.height)
            val pictureHeight = if (picture == null) 0f else picture.height * scale
            if (picture != null) canvasFor(layout.height + pictureHeight) // so that it stays with its line
            for (index in 0 until layout.lineCount) {
                val top = layout.getLineTop(index)
                val height = (layout.getLineBottom(index) - top).toFloat()
                canvasFor(height).drawText(line, layout.getLineStart(index), layout.getLineEnd(index), MARGIN, y + layout.getLineBaseline(index) - top, paint)
                y += height
            }
            if (picture != null) {
                canvasFor(pictureHeight).drawBitmap(picture, null, RectF(MARGIN, y, MARGIN + picture.width * scale, y + pictureHeight), Paint(Paint.FILTER_BITMAP_FLAG))
                y += pictureHeight
            }
            y += LINE_GAP
        }
        page?.let(document::finishPage)
        target.outputStream().use(document::writeTo)
    } finally {
        document.close()
    }
}

/** Android stores every pixel in a PDF, so many pictures have to be smaller. */
private fun sizeFor(count: Int) = if (count <= 8) 1600 else if (count <= 20) 1200 else 900
