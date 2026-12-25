package app.glaud


import app.glaud.work.Device
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.glaud.audio.CaptureHelper
import app.glaud.recording.RecordingWatch
import app.glaud.audio.SpeakerSink
import app.glaud.audio.exportWav
import app.glaud.audio.guardAgainstCrashes
import app.glaud.audio.importAudioFile
import app.glaud.audio.keepAwake
import app.glaud.audio.openDesktopSource
import app.glaud.picture.NewPicture
import app.glaud.picture.PicturesForChat
import app.glaud.store.ChatApp
import app.glaud.store.ModelState
import app.glaud.data.RecordingKind
import app.glaud.data.Pairing
import app.glaud.sync.Receiver
import app.glaud.sync.ReceiverIdentity
import app.glaud.sync.Relay
import app.glaud.sync.RelayReceiver
import app.glaud.sync.ScriptMailbox
import app.glaud.sync.SyncServer
import app.glaud.sync.findOnNetwork
import app.glaud.ui.AppModel
import app.glaud.ui.Platform
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.lang.management.ManagementFactory
import java.net.URI
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.text.Normalizer
import javax.imageio.ImageIO
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

internal val WEB_ADDRESS = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "tif", "tiff")

internal fun isPicture(name: String) = name.substringAfterLast('.').lowercase() in PICTURES

/** Editing a picture changes the second of these, and copying it on Windows the first. */
internal fun madeAt(file: File): Long? = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
    .run { listOf(creationTime(), lastModifiedTime()) }.map { it.toMillis() }.filter { it > 0 }.minOrNull()

internal fun pngOf(image: Image): ByteArray {
    val drawn = image as? BufferedImage ?: BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB)
        .apply { createGraphics().run { drawImage(image, 0, 0, null); dispose() } }
    return ByteArrayOutputStream().also { ImageIO.write(drawn, "png", it) }.toByteArray()
}

internal fun memoryBytes(): Long = (ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize


internal fun DesktopApp.choosePicturesTo() {
        val dialog = FileDialog(null as Frame?, "Add pictures").apply {
            isMultipleMode = true
            setFilenameFilter { _, name -> isPicture(name) }
            isVisible = true
        }
        addPictures(dialog.files.toList())
        }

internal fun DesktopApp.pastePicturesTo(): Boolean = try {
        addPictures(Toolkit.getDefaultToolkit().systemClipboard.getContents(null))
    } catch (_: IllegalStateException) { // Windows: another program is using it at this moment
        false
    }

internal fun DesktopApp.addPicturesTo(from: Transferable?): Boolean {
        fun has(flavor: DataFlavor) = from?.isDataFlavorSupported(flavor) == true
        if (has(DataFlavor.javaFileListFlavor)) {
            return addPictures((from!!.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>().filter { isPicture(it.name) })
        }
        if (!has(DataFlavor.imageFlavor)) return false
        // Text that comes with a picture of itself, such as from a spreadsheet, is meant as text. Firefox only adds where a picture is from.
        val text = if (has(DataFlavor.stringFlavor)) from!!.getTransferData(DataFlavor.stringFlavor) as String else null
        if (text != null && !WEB_ADDRESS.matches(text.trim())) return false
        val image = from!!.getTransferData(DataFlavor.imageFlavor) as Image
        model.addPictures(listOf { NewPicture("", null, pngOf(image)) })
        return true
        }

internal fun DesktopApp.addPicturesTo(files: List<File>): Boolean {
        model.addPictures(
            files.map { file ->
                { NewPicture(file.name, madeAt(file), file.readBytes()) }
            },
        )
        return files.isNotEmpty()
        }
