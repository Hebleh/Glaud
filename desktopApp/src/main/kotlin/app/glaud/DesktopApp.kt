package app.glaud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.glaud.ai.ModelCatalog
import app.glaud.ai.Workload
import app.glaud.audio.CaptureHelper
import app.glaud.audio.SpeakerSink
import app.glaud.audio.exportWav
import app.glaud.audio.guardAgainstCrashes
import app.glaud.audio.importAudioFile
import app.glaud.audio.keepAwake
import app.glaud.audio.openDesktopSource
import app.glaud.store.ChatApp
import app.glaud.store.RecordingKind
import app.glaud.sync.Pairing
import app.glaud.sync.ReceiverIdentity
import app.glaud.sync.SyncServer
import app.glaud.ui.AppModel
import app.glaud.ui.Platform
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Everything Glaud does on a Mac or PC, apart from drawing its window. */
class DesktopApp(root: File) : Platform, AutoCloseable {
    // A failure in one job must not take down the app, which may be recording.
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> model.message = e.message ?: "$e" })
    private val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
    val glaud: Glaud = Glaud(root, Workload(threads, contextTokens = 8_192), scope, ::SpeakerSink)
    val model: AppModel = AppModel(glaud, this)
    private var server by mutableStateOf<SyncServer?>(null)
    private val exports = File(root, "exports")

    init {
        glaud.recorder.onProblem = { model.message = it }
        glaud.onRecorded = { scope.launch(Dispatchers.IO) { glaud.library.reserveSpace() } }
        scope.launch(Dispatchers.IO) {
            exports.deleteRecursively()
            glaud.library.emptyOldTrash()
            glaud.library.reserveSpace()
        }
        scope.launch { glaud.models.states.map { it[ModelCatalog.speech.id] }.distinctUntilChanged().collect { glaud.resumeWork() } }
        scope.launch {
            glaud.library.settings.map { it.receiveFromPhone }.distinctUntilChanged().collect { on -> receiveFromPhone(on) }
        }
        scope.launch {
            var guard: AutoCloseable? = null
            glaud.recorder.isRecording.collect { recording ->
                guard?.close()
                guard = if (recording) guardAgainstCrashes(glaud.library.activeFile) else null
            }
        }
        scope.launch {
            var awake: AutoCloseable? = null
            combine(glaud.recorder.isRecording, glaud.processor.jobs) { recording, jobs -> recording || jobs.isNotEmpty() }
                .distinctUntilChanged().collect { busy ->
                    awake?.close()
                    awake = if (busy) keepAwake() else null
                }
        }
    }

    /** Carries on with a recording that was cut off by a crash or a restart. Returns true if it is running again. */
    fun recover(): Boolean {
        val id = glaud.library.interrupted ?: return false
        if (glaud.library.worthContinuing() != null) continueRecording(id)
        if (glaud.recorder.isRecording.value) return true
        attempt { glaud.library.setActive(null) }
        model.message = "The last recording was interrupted. Everything up to then is saved. Open it to continue."
        model.openRecording = id
        return false
    }

    private fun receiveFromPhone(on: Boolean) {
        server?.close()
        server = null
        if (!on) return
        try {
            server = SyncServer(glaud.library, glaud.processor, ReceiverIdentity(glaud.library.root), canSummarize = glaud::canSummarize)
        } catch (e: IOException) {
            glaud.library.updateSettings { it.copy(receiveFromPhone = false) }
            model.message = "Could not start receiving: ${e.message}"
        }
    }

    override val isPhone = false
    override val canRecordComputerAudio = CaptureHelper.isAvailable

    override fun startRecording(kind: RecordingKind) = record { glaud.recorder.start(kind) { openSource(kind) } }

    override fun continueRecording(id: String) {
        val kind = glaud.library.get(id)?.kind ?: return
        record { glaud.recorder.resume(id) { openSource(kind) } }
    }

    private fun openSource(kind: RecordingKind) = openDesktopSource(withComputerAudio = kind in glaud.library.settings.value.computerAudioFor)

    private fun record(start: () -> Unit) {
        try {
            start()
        } catch (e: Exception) {
            model.message = e.message ?: "Could not start recording"
        }
    }

    override fun importAudio() {
        val dialog = FileDialog(null as Frame?, "Import audio").apply {
            isMultipleMode = true
            isVisible = true
        }
        for (file in dialog.files) {
            scope.launch(Dispatchers.IO) {
                try {
                    glaud.import(file.nameWithoutExtension) { importAudioFile(file, it) }
                } catch (e: Exception) {
                    model.message = e.message ?: "Could not import ${file.name}"
                }
            }
        }
    }

    override fun openChat(text: String, app: ChatApp) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        Desktop.getDesktop().browse(URI(app.url))
    }

    override fun shareForChat(name: String, text: String, app: ChatApp) = copyFiles(app) { folder ->
        listOf(File(folder, fileName(name) + ".txt").apply { writeText(text) })
    }

    override fun openChatWithAudio(name: String, audio: File, prompt: String, app: ChatApp) = copyFiles(app) { folder ->
        model.message = "Preparing the audio…"
        listOf(File(folder, "Instructions.txt").apply { writeText(prompt) }) + exportWav(audio, folder, fileName(name))
    }

    /** Puts files on the clipboard, because a web page cannot be handed a file directly. */
    private fun copyFiles(app: ChatApp, prepare: (File) -> List<File>) {
        scope.launch(Dispatchers.IO) {
            try {
                exports.deleteRecursively() // the previous ones, which can be large
                exports.mkdirs()
                val files = prepare(exports)
                Toolkit.getDefaultToolkit().systemClipboard.setContents(CopiedFiles(files), null)
                Desktop.getDesktop().browse(URI(app.url))
                val what = if (files.size == 1) "one file" else "${files.size} files"
                model.message = "Copied as $what. Paste into ${app.label} and send."
            } catch (e: Exception) {
                model.message = "Could not prepare that: ${e.message}"
            }
        }
    }

    private class CopiedFiles(private val files: List<File>) : Transferable {
        override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.javaFileListFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
        override fun getTransferData(flavor: DataFlavor): Any =
            if (isDataFlavorSupported(flavor)) files else throw UnsupportedFlavorException(flavor)
    }

    private fun fileName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "-")

    override fun saveOrShareFile(name: String, text: String) {
        val dialog = FileDialog(null as Frame?, "Save notes", FileDialog.SAVE).apply {
            file = fileName(name) + ".md"
            isVisible = true
        }
        val target = dialog.files.firstOrNull() ?: return
        try {
            target.writeText(text)
            model.message = "Saved ${target.name}"
        } catch (e: IOException) {
            model.message = "Could not save: ${e.message}"
        }
    }

    override fun pairing(): Pairing? = server?.pairing()

    override fun qrCode(text: String): List<BooleanArray> {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
        return List(matrix.height) { y -> BooleanArray(matrix.width) { x -> matrix[x, y] } }
    }

    /** Finishes the current recording, if any, so nothing is lost. */
    override fun close() {
        glaud.recorder.stop()
        glaud.player.stop()
        server?.close()
        scope.cancel()
    }
}
