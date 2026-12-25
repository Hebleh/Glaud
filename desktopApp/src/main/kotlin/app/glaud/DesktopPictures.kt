package app.glaud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.glaud.picture.NewPicture
import app.glaud.ui.AppModel
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Pictures that someone chooses, pastes, or drops on the window. */
internal class DesktopPictures(private val model: AppModel) {
    fun choose() {
        val dialog = FileDialog(null as Frame?, "Add pictures").apply {
            isMultipleMode = true
            setFilenameFilter { _, name -> isPicture(name) }
            isVisible = true
        }
        add(dialog.files.toList())
    }

    /** Windows refuses while another program is using the clipboard, or if the one that copied something is gone. */
    fun paste(): Boolean = runCatching { add(Toolkit.getDefaultToolkit().systemClipboard.getContents(null)) }.getOrDefault(false)

    /** From the clipboard, or dropped on the window: files, or a picture without one. Returns false if there is no picture. */
    fun add(from: Transferable?): Boolean {
        fun has(flavor: DataFlavor) = from?.isDataFlavorSupported(flavor) == true
        if (has(DataFlavor.javaFileListFlavor)) {
            return add((from!!.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>().filter { isPicture(it.name) })
        }
        if (!has(DataFlavor.imageFlavor)) return false
        // Text that comes with a picture of itself, such as from a spreadsheet, is meant as text. Firefox only adds where a picture is from.
        val text = if (has(DataFlavor.stringFlavor)) from!!.getTransferData(DataFlavor.stringFlavor) as String else null
        if (text != null && !WEB_ADDRESS.matches(text.trim())) return false
        val image = from!!.getTransferData(DataFlavor.imageFlavor) as Image
        model.addPictures(listOf { NewPicture("", null, pngOf(image)) })
        return true
    }

    private fun add(files: List<File>): Boolean {
        model.addPictures(
            files.map { file ->
                { NewPicture(file.name, madeAt(file), file.readBytes()) }
            },
        )
        return files.isNotEmpty()
    }
}

private val WEB_ADDRESS = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "tif", "tiff")

private fun isPicture(name: String) = name.substringAfterLast('.').lowercase() in PICTURES

/** Editing a picture changes the second of these, and copying it on Windows the first. */
private fun madeAt(file: File): Long? = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
    .run { listOf(creationTime(), lastModifiedTime()) }.map { it.toMillis() }.filter { it > 0 }.minOrNull()

private fun pngOf(image: Image): ByteArray {
    val drawn = image as? BufferedImage ?: BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB)
        .apply { createGraphics().run { drawImage(image, 0, 0, null); dispose() } }
    return ByteArrayOutputStream().also { ImageIO.write(drawn, "png", it) }.toByteArray()
}
