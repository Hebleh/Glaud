package app.glaud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.glaud.audio.CaptureHelper
import app.glaud.audio.RecordingWatch
import app.glaud.audio.SpeakerSink
import app.glaud.audio.exportWav
import app.glaud.audio.guardAgainstCrashes
import app.glaud.audio.importAudioFile
import app.glaud.audio.keepAwake
import app.glaud.audio.openDesktopSource
import app.glaud.store.ChatApp
import app.glaud.store.ModelState
import app.glaud.store.RecordingKind
import app.glaud.sync.Pairing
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
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.io.IOException
import java.lang.management.ManagementFactory
import java.net.URI
import java.text.Normalizer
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

/** Everything Glaud does on a Mac or PC, apart from drawing its window. */
class DesktopApp(root: File) : Platform, AutoCloseable {
    // A failure in one job must not take down the app, which may be recording.
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> model.message = e.message ?: "$e" })
    private val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
    val glaud: Glaud = Glaud(root, Device(isPhone = false, threads, memoryBytes(), CaptureHelper.programs), scope, ::SpeakerSink)
    val model: AppModel = AppModel(glaud, this)
    private val identity by lazy { ReceiverIdentity(root) }
    private val receiver = Receiver(glaud.library, glaud.processor)
    private var server by mutableStateOf<SyncServer?>(null)
    override var relayProblem: String? by mutableStateOf(null)
        private set
    private val sendNow = Channel<Unit>(Channel.CONFLATED)
    private val exports = File(root, "exports")
    /** What cannot wait until someone opens the window. It is [urgent] if sound is being lost, or soon will be. */
    class Alert(val title: String, val text: String, val urgent: Boolean)

    private val _alerts = MutableSharedFlow<Alert>(replay = 1)
    val alerts = _alerts.asSharedFlow()

    private fun alert(title: String, text: String, urgent: Boolean = true) {
        model.message = text
        scope.launch { _alerts.emit(Alert(title, text, urgent)) }
    }

    init {
        glaud.recorder.onProblem = { alert("Check your recording", it) }
        scope.launch {
            val silence = "No sound is coming in. Check the microphone, and whether this computer lets Glaud use it."
            val permission = if (CaptureHelper.isMac) " Also check that Glaud is on under System Settings, Privacy & Security, Screen & System Audio Recording." else ""
            val computerSilence = "This computer has been silent. If you can hear a call, play it through the speakers, so that the microphone picks it up.$permission"
            val watch = RecordingWatch(silenceMs = 20_000, silence, computerSilence, freeBytes = { root.usableSpace }) { title, text ->
                alert(title, text, urgent = text != computerSilence) // which is normal in a meeting without a call
            }
            while (true) {
                watch.check(glaud.recorder.live.value)
                delay(1_000)
            }
        }
        glaud.onSendToComputer = { sendNow.trySend(Unit) }
        glaud.onRecorded = { scope.launch(Dispatchers.IO) { glaud.library.reserveSpace() } }
        scope.launch(Dispatchers.IO) {
            exports.deleteRecursively()
            glaud.library.emptyOldTrash()
            glaud.library.reserveSpace()
        }
        scope.launch { glaud.speechModel.state.map { it == ModelState.Ready }.distinctUntilChanged().collect { glaud.resumeWork() } }
        scope.launch {
            glaud.library.settings.map { it.receiveFromPhone }.distinctUntilChanged().collect { on -> receiveFromPhone(on) }
        }
        scope.launch {
            glaud.library.settings.map { if (it.receiveFromPhone) it.relay else null }.distinctUntilChanged().collectLatest { relay ->
                relayProblem = null
                if (relay != null) watchRelay(RelayReceiver(Relay.open(relay, identity.token), receiver))
            }
        }
        scope.launch {
            while (true) {
                glaud.recorder.isRecording.first { !it }
                glaud.sync { runInterruptible(Dispatchers.IO) { findOnNetwork(it) } }
                withTimeoutOrNull(15.minutes) { sendNow.receive() }
            }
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
        glaud.endInterrupted()
        alert("A recording was cut short", "Everything up to then is saved. Open it to continue.")
        model.openRecording = id
        return false
    }

    /** Only stopping ends a recording. Returns true, and says why, if one is running. */
    internal fun refuseToQuit(): Boolean {
        if (!glaud.recorder.isRecording.value) return false
        model.message = "Still recording. Press Stop before you quit Glaud."
        return true
    }

    private fun receiveFromPhone(on: Boolean) {
        server?.close()
        server = null
        if (!on) return
        try {
            server = SyncServer(receiver, identity, relay = { glaud.library.settings.value.relay })
        } catch (e: IOException) {
            glaud.library.updateSettings { it.copy(receiveFromPhone = false) }
            model.message = "Could not start receiving: ${e.message}"
        }
    }

    private suspend fun watchRelay(relay: RelayReceiver) {
        while (true) {
            glaud.recorder.isRecording.first { !it }
            relayProblem = try {
                runInterruptible(Dispatchers.IO, relay::poll)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "The relay does not work right now: ${e.message}"
            }
            delay(2.minutes)
        }
    }

    override fun copyRelayScript() {
        copy(relayScript())
        Desktop.getDesktop().browse(URI("https://script.google.com/create"))
        model.message = "Copied. Replace everything on the page that opens with it."
    }

    /** `relay/Code.gs`, ready to use with this computer. */
    internal fun relayScript(): String = DesktopApp::class.java.getResource("/Code.gs")!!.readText().replace("filled in by Glaud", Relay.secretFor(identity.token))

    override fun useRelay(address: String) {
        val relay = ScriptMailbox.deploymentIn(address)
        if (relay == null) {
            model.message = "That is not the address of a web app. It starts with https://script.google.com and ends in /exec."
            return
        }
        model.message = "Checking the relay…"
        scope.launch(Dispatchers.IO) {
            try {
                Relay.open(relay, identity.token).list()
                glaud.library.updateSettings { it.copy(relay = relay) }
                model.message = "The relay works. Paired devices use it after they next reach this computer directly, or scan its code again."
            } catch (e: IOException) {
                model.message = e.message
            }
        }
    }

    override val isPhone = false
    override val canRecordComputerAudio = CaptureHelper.isAvailable

    override fun startRecording(kind: RecordingKind) = record { glaud.recorder.start(kind) { openSource(kind) } }

    override fun continueRecording(id: String) {
        val kind = glaud.library.get(id)?.kind ?: return
        record { glaud.recorder.resume(id) { openSource(kind) } }
    }

    private fun openSource(kind: RecordingKind) =
        openDesktopSource(withComputerAudio = kind in glaud.library.settings.value.computerAudioFor, forClass = kind == RecordingKind.Class)

    private fun record(start: () -> Unit) {
        try {
            start()
        } catch (e: Exception) {
            alert("Not recording", e.message ?: "The microphone is not available")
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

    override fun copy(text: String) = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)

    override fun openChat(text: String, app: ChatApp) {
        copy(text)
        Desktop.getDesktop().browse(URI(app.url))
    }

    override fun shareForChat(name: String, text: String, app: ChatApp) = copyFiles(app) { folder ->
        listOf(File(folder, fileName(name) + ".txt").apply { writeText(text) })
    }

    override fun openChatWithAudio(name: String, audio: File, prompt: String, app: ChatApp) = copyFiles(app) { folder ->
        model.preparing = 0f
        try {
            listOf(File(folder, "Instructions.txt").apply { writeText(prompt) }) + exportWav(audio, folder, fileName(name)) { model.preparing = it }
        } finally {
            model.preparing = null
        }
    }

    /** Puts files on the clipboard, because a web page cannot be handed a file directly. */
    private fun copyFiles(app: ChatApp, prepare: (File) -> List<File>) {
        scope.launch(Dispatchers.IO) {
            try {
                exports.deleteRecursively() // the previous ones, which can be large
                exports.mkdirs()
                val files = prepare(exports)
                if (!CaptureHelper.isMac || !copyOnMac(files)) Toolkit.getDefaultToolkit().systemClipboard.setContents(CopiedFiles(files), null)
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

private fun memoryBytes(): Long = (ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize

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
