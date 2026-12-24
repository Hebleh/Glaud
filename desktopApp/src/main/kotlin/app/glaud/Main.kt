package app.glaud

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import app.glaud.audio.CaptureHelper
import app.glaud.store.RecordingKind
import app.glaud.ui.App
import java.awt.Desktop
import java.awt.desktop.AppReopenedListener
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image

fun main() {
    // Not in Documents, which Windows and macOS often copy to the cloud.
    val root = File(System.getProperty("glaud.home") ?: "${System.getProperty("user.home")}/Glaud").apply { mkdirs() }

    // A second launch brings up the first one's window instead of recording over it.
    val showRequest = File(root, ".show")
    val lock = RandomAccessFile(File(root, ".lock"), "rw").channel.tryLock()
    if (lock == null) {
        showRequest.createNewFile()
        return
    }
    showRequest.delete()

    val app = DesktopApp(root)
    val iconImage = Image.makeFromEncoded(DesktopApp::class.java.getResourceAsStream("/icon.png")!!.readBytes()).toComposeImageBitmap()

    application(exitProcessOnExit = false) {
        val icon = remember { BitmapPainter(iconImage) }
        val tray = rememberTrayState()
        var visible by remember { mutableStateOf(true) }
        val recording by app.glaud.recorder.isRecording.collectAsState()
        val live by app.glaud.recorder.live.collectAsState()

        LaunchedEffect(Unit) {
            if (CaptureHelper.isMac) Desktop.getDesktop().addAppEventListener(AppReopenedListener { visible = true })
            while (true) {
                if (showRequest.delete()) visible = true
                delay(500)
            }
        }
        LaunchedEffect(Unit) {
            app.glaud.finished.collect { tray.sendNotification(Notification(it.title, "Your notes are ready.")) }
        }

        val quit = {
            app.close()
            exitApplication()
        }

        Tray(icon, tray, tooltip = if (recording) "Glaud is recording" else "Glaud", onAction = { visible = true }) {
            if (recording) {
                Item("Stop recording") { app.glaud.recorder.stop() }
                Item("Mark this moment") { app.glaud.recorder.mark() }
                Item(if (live?.paused == true) "Resume" else "Pause") { app.glaud.recorder.setPaused(live?.paused != true) }
            } else {
                for (kind in RecordingKind.entries) Item("Record ${kind.label.lowercase()}") { app.startRecording(kind) }
            }
            Separator()
            Item("Open Glaud") { visible = true }
            Item("Quit", onClick = quit)
        }

        Window(
            onCloseRequest = { visible = false }, // recording and processing carry on in the tray
            visible = visible,
            title = if (recording) "Glaud, recording" else "Glaud",
            icon = icon,
            state = rememberWindowState(size = DpSize(1120.dp, 760.dp)),
        ) {
            App(app.model)
        }
    }
    lock.close()
    System.exit(0) // native audio and model threads would otherwise keep the process alive
}
