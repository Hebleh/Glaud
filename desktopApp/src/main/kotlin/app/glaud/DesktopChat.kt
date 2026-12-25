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

internal fun DesktopApp.openChatTo(text: String, app: ChatApp): String {
        copy(text)
        Desktop.getDesktop().browse(URI(app.url))
        return "Copied. Paste it into ${app.label}."
        }

internal fun DesktopApp.shareForChatTo(name: String, pictures: PicturesForChat, app: ChatApp?, text: (String?) -> String): Unit = copyFiles(app ?: glaud.library.settings.value.chatApp) { folder ->
            val about = pictures.about.takeIf { app != null }
            listOf(File(folder, fileName(name) + ".txt").apply { writeText(text(about)) }) + if (about == null) emptyList() else pictures.writeTo(folder)
        }

internal fun DesktopApp.openChatWithAudioTo(name: String, audio: File, prompt: String, pictures: PicturesForChat?, app: ChatApp): Unit = copyFiles(app) { folder ->
        model.preparing = 0f
        try {
            listOf(File(folder, "Instructions.txt").apply { writeText(prompt) }) + exportWav(audio, folder, fileName(name)) { model.preparing = it } +
                pictures?.writeTo(folder).orEmpty()
        } finally {
            model.preparing = null
        }
    }

internal fun DesktopApp.copyFilesTo(app: ChatApp, prepare: (File) -> List<File>) {
        scope.launch(Dispatchers.IO) {
            try {
                val folder = newExportFolder()
                val files = prepare(folder)
                if (!CaptureHelper.isMac || !copyOnMac(files)) Toolkit.getDefaultToolkit().systemClipboard.setContents(CopiedFiles(files), null)
                Desktop.getDesktop().browse(URI(app.url))
                val what = if (files.size == 1) "one file" else "${files.size} files"
                model.message = "Copied as $what. Paste into ${app.label} and send."
            } catch (e: Exception) {
                model.message = "Could not prepare that: ${e.message}"
            }
        }
        }

internal fun DesktopApp.saveOrShareFileTo(name: String, text: String, pictures: Map<String, File>) {
        val dialog = FileDialog(null as Frame?, "Save notes", FileDialog.SAVE).apply {
            file = fileName(name) + ".md"
            isVisible = true
        }
        saveNotes(dialog.files.firstOrNull() ?: return, text, pictures)
        }

internal fun DesktopApp.saveNotesTo(chosen: File, text: String, pictures: Map<String, File>) {
        try {
            val target = if (pictures.isEmpty()) chosen else File(File(chosen.parentFile, chosen.nameWithoutExtension).apply { mkdir() }, chosen.name)
            for ((pictureName, file) in pictures) file.copyTo(File(target.parentFile, pictureName), overwrite = true)
            target.writeText(text)
            model.message = if (pictures.isEmpty()) "Saved ${target.name}" else "Saved the folder ${target.parentFile.name}"
        } catch (e: IOException) {
            model.message = "Could not save: ${e.message}"
        }
        }

internal class CopiedFiles(private val files: List<File>) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any =
        if (isDataFlavorSupported(flavor)) files else throw UnsupportedFlavorException(flavor)
}


/**
 * Puts files on the clipboard like the Finder does. What Java puts there works in Safari, but Chrome finds no file with a
 * space in its name, and never more than one.
 *
 * macOS only collects the files a moment later, and often lost all but the first one or two when the program that copied
 * them had ended by then. So that program waits until another one has seen them all.
 */
internal fun copyOnMac(files: List<File>, clipboard: String = "Apple CFPasteboard general"): Boolean {
    fun run(script: String, arguments: List<String> = emptyList()): Process =
        ProcessBuilder(listOf("osascript", "-l", "JavaScript", "-e", "ObjC.import('AppKit')\n$script", clipboard) + arguments).redirectErrorStream(true).start()
    return try {
        fun same(paths: List<String>) = paths.map { Normalizer.normalize(it, Normalizer.Form.NFC) } // macOS takes letters like é apart
        val paths = files.map { it.path }
        val copying = run(COPY, paths)
        try {
            if (copying.inputReader().readLine() != "true") return false
            while (copying.isAlive) if (same(run(LOOK).inputReader().readLines()) == same(paths)) return true
            false
        } finally {
            copying.destroy()
        }
    } catch (_: IOException) {
        false
    }
}

private const val COPY = $$"""
    function run([name, ...paths]) {
        const clipboard = $.NSPasteboard.pasteboardWithName(name)
        clipboard.clearContents
        console.log(clipboard.writeObjects($(paths.map(path => $.NSURL.fileURLWithPath(path)))))
        delay(5)
    }
"""

private const val LOOK = $$"""
    function run([name]) {
        const files = $.NSPasteboard.pasteboardWithName(name).readObjectsForClassesOptions($([$.NSURL]), $())
        return ObjC.unwrap(files).map(file => ObjC.unwrap(file.path)).join('\n')
    }
"""

@Synchronized
internal fun DesktopApp.clearOldExportsTo() {
        val anHourAgo = System.currentTimeMillis() - 3_600_000
        exports.listFiles().orEmpty().filter { (it.name.toLongOrNull() ?: 0) < anHourAgo }.forEach { it.deleteRecursively() }
        }

@Synchronized
internal fun DesktopApp.newExportFolderTo(): File {
        clearOldExports()
        return generateSequence(System.currentTimeMillis()) { it + 1 }.map { File(exports, "$it") }.first { it.mkdirs() }
        }
