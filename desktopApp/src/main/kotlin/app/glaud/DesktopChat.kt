package app.glaud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.glaud.audio.CaptureHelper
import app.glaud.audio.exportWav
import app.glaud.calendar.CalendarEvent
import app.glaud.picture.PicturesForChat
import app.glaud.store.ChatApp
import app.glaud.ui.AppModel
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.text.Normalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Hands text, sound and pictures to a chat app. Files go through the clipboard, because a web page cannot be handed one directly. */
internal class DesktopChat(private val model: AppModel, private val scope: CoroutineScope, root: File) {
    private val exports = File(root, "exports")

    fun open(text: String, app: ChatApp): String = copyAndOpen(text, app.url, "Copied. Paste it into ${app.label}.")

    /** Returns what to tell the user: [next], or that it did not work. */
    fun copyAndOpen(text: String, address: String, next: String): String {
        if (!putOnClipboard(StringSelection(text))) return CLIPBOARD_BUSY
        Desktop.getDesktop().browse(URI(address))
        return next
    }

    fun openCalendar(event: CalendarEvent) = Desktop.getDesktop().browse(URI(event.link()))

    fun share(name: String, pictures: PicturesForChat, app: ChatApp?, text: (String?) -> String) =
        copyFiles(app ?: model.glaud.library.settings.value.chatApp) { folder ->
            val about = pictures.about.takeIf { app != null }
            listOf(File(folder, fileName(name) + ".txt").apply { writeText(text(about)) }) + if (about == null) emptyList() else pictures.writeTo(folder)
        }

    fun openWithAudio(name: String, audio: File, prompt: String, pictures: PicturesForChat?, app: ChatApp) = copyFiles(app) { folder ->
        model.preparing = 0f
        try {
            listOf(File(folder, "Instructions.txt").apply { writeText(prompt) }) + exportWav(audio, folder, fileName(name)) { model.preparing = it } +
                pictures?.writeTo(folder).orEmpty()
        } finally {
            model.preparing = null
        }
    }

    fun copyFiles(app: ChatApp, prepare: (File) -> List<File>) {
        scope.launch(Dispatchers.IO) {
            try {
                val folder = newExportFolder()
                val files = prepare(folder)
                if (!(CaptureHelper.isMac && copyOnMac(files)) && !putOnClipboard(CopiedFiles(files))) throw IOException(CLIPBOARD_BUSY)
                Desktop.getDesktop().browse(URI(app.url))
                val what = if (files.size == 1) "one file" else "${files.size} files"
                model.message = "Copied as $what. Paste into ${app.label} and send."
            } catch (e: Exception) {
                model.message = "Could not prepare that: ${e.message}"
            }
        }
    }

    /** They can be large, but a browser may still be uploading the ones from the last hour. Each has a folder with its time as the name. */
    @Synchronized
    fun clearOldExports() {
        val anHourAgo = System.currentTimeMillis() - 3_600_000
        exports.listFiles().orEmpty().filter { (it.name.toLongOrNull() ?: 0) < anHourAgo }.forEach { it.deleteRecursively() }
    }

    @Synchronized
    private fun newExportFolder(): File {
        clearOldExports()
        return generateSequence(System.currentTimeMillis()) { it + 1 }.map { File(exports, "$it") }.first { it.mkdirs() }
    }

    fun save(name: String, text: String, pictures: Map<String, File>) {
        val dialog = FileDialog(null as Frame?, "Save notes", FileDialog.SAVE).apply {
            file = fileName(name) + ".md"
            isVisible = true
        }
        saveNotes(dialog.files.firstOrNull() ?: return, text, pictures)
    }

    /** With pictures, everything goes into a folder of its own. */
    fun saveNotes(chosen: File, text: String, pictures: Map<String, File>) {
        try {
            val target = if (pictures.isEmpty()) chosen else File(File(chosen.parentFile, chosen.nameWithoutExtension).apply { mkdir() }, chosen.name)
            for ((pictureName, file) in pictures) file.copyTo(File(target.parentFile, pictureName), overwrite = true)
            target.writeText(text)
            model.message = if (pictures.isEmpty()) "Saved ${target.name}" else "Saved the folder ${target.parentFile.name}"
        } catch (e: IOException) {
            model.message = "Could not save: ${e.message}"
        }
    }

    private fun fileName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "-")
}

internal const val CLIPBOARD_BUSY = "Another program is using the clipboard. Try again."

/** Windows lets only one program at a time use the clipboard. That is over in a moment, and if not, this returns false. */
internal fun putOnClipboard(content: Transferable, clipboard: Clipboard = Toolkit.getDefaultToolkit().systemClipboard): Boolean {
    repeat(10) {
        try {
            clipboard.setContents(content, null)
            return true
        } catch (_: IllegalStateException) {
            Thread.sleep(50)
        }
    }
    return false
}

private class CopiedFiles(private val files: List<File>) : Transferable {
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
