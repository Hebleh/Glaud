package app.glaud

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.graphics.toPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.glaud.audio.AFTER_CRASH
import app.glaud.audio.CaptureHelper
import app.glaud.audio.Signal
import app.glaud.data.Mark
import app.glaud.data.RecordingKind
import app.glaud.data.attempt
import app.glaud.ui.App
import app.glaud.ui.Tab
import java.awt.Color
import java.awt.Desktop
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.Taskbar
import java.awt.TrayIcon.MessageType
import java.awt.desktop.AppReopenedListener
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map

fun main(vararg args: String) {
    if (CaptureHelper.isMac) keepFullSpeedWhileHidden()
    val root = (System.getProperty("glaud.home")?.let(::File) ?: dataFolder(File(System.getProperty("user.home")))).apply { mkdirs() }

    // A second launch brings up the first one's window instead of recording over it.
    val showRequest = File(root, ".show")
    val lock = RandomAccessFile(File(root, ".lock"), "rw").channel.tryLock()
    if (lock == null) {
        showRequest.createNewFile()
        return
    }
    showRequest.delete()

    val app = DesktopApp(root)
    Runtime.getRuntime().addShutdownHook(Thread { app.glaud.recorder.stop() }) // shutting down or signing out mid-recording
    val continued = app.recover()
    // Whoever opens Glaud wants to see that it records again.
    val screens = Screens(app, showRequest, File(root, "errors.txt"), continued, hidden = continued && AFTER_CRASH in args)
    // If the screens fail as a whole, a recording goes on without them while they are started again.
    while (!screens.run() && app.glaud.recorder.isRecording.value) Thread.sleep(1_000)
    lock.close()
    System.exit(0) // native audio and model threads would otherwise keep the process alive
}

/**
 * Where everything is kept. Not in Documents, which Windows and macOS often copy to the cloud. And not among the source
 * code, which `git clone` puts in the very same place, and which people later delete or publish.
 */
internal fun dataFolder(home: File): File {
    val usual = File(home, "Glaud")
    val other = File(home, "Glaud recordings")
    fun File.isInUse() = File(this, "recordings").exists()
    return if (!usual.isInUse() && (other.isInUse() || File(usual, "settings.gradle.kts").exists())) other else usual
}

/** macOS slows down apps whose window is hidden, which it calls App Nap. It reads this setting when the app opens its first window. */
private fun keepFullSpeedWhileHidden() = attempt {
    ProcessBuilder("defaults", "write", "app.glaud", "NSAppSleepDisabled", "-bool", "YES").start().waitFor(2, TimeUnit.SECONDS)
}

/** The window and the tray icon. */
private class Screens(private val app: DesktopApp, private val showRequest: File, private val errors: File, private val continued: Boolean, hidden: Boolean) {
    private val icon = iconWithDot(null).toPainter()
    private val recordingIcon = iconWithDot(Color(0xE5322D)).toPainter()
    private val troubleIcon = iconWithDot(Color(0xFFB300)).toPainter()
    private val isTest = System.getProperty("glaud.keepNotifications") != null // so nothing comes up on the screen of whoever uses this computer
    private val mac = if (CaptureHelper.isMac && !isTest) MacNotifications(showRequest) else null
    private var visible by mutableStateOf(!hidden)
    private var crashes by mutableStateOf(0)

    /** Returns true when the user has quit, and false after a crash. */
    fun run(): Boolean {
        var hasQuit = false
        try {
            application(exitProcessOnExit = false) {
                Contents(
                    onQuit = {
                        hasQuit = true
                        app.close()
                        exitApplication()
                    },
                )
            }
        } catch (e: Throwable) {
            log(e)
            visible = false
        }
        return hasQuit
    }

    /** Cmd+Q, the Dock and logging out of a Mac would end a running recording without asking. */
    private fun mayQuit(): Boolean {
        if (!app.refuseToQuit()) return true
        visible = true
        return false
    }

    private fun log(e: Throwable) = attempt {
        if (errors.length() > 1_000_000) errors.delete()
        errors.appendText("${Instant.now()} ${e.stackTraceToString()}\n")
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun ApplicationScope.Contents(onQuit: () -> Unit) {
        val recording by app.glaud.recorder.isRecording.collectAsState()
        // Not the whole state, which changes all the time while recording and would keep the computer busy.
        val paused by remember { app.glaud.recorder.live.map { it?.paused == true }.distinctUntilChanged() }.collectAsState(false)
        val trouble by remember {
            app.glaud.recorder.live.map { it != null && (it.paused || it.problem != null || it.signal == Signal.Silent) }.distinctUntilChanged()
        }.collectAsState(false)
        val status = if (trouble) troubleIcon else if (recording) recordingIcon else icon
        LaunchedEffect(visible) { if (visible) app.glaud.contactComputer() }

        LaunchedEffect(Unit) {
            if (CaptureHelper.isMac) {
                Desktop.getDesktop().addAppEventListener(AppReopenedListener { visible = true })
                Desktop.getDesktop().setPreferencesHandler { // Cmd+comma, and Settings in the menu
                    app.model.tab = Tab.Settings
                    visible = true
                }
                Desktop.getDesktop().setQuitHandler { _, response -> if (mayQuit()) response.performQuit() else response.cancelQuit() }
            }
            while (true) {
                if (showRequest.delete()) visible = true
                delay(500)
            }
        }
        fun notify(title: String, text: String, type: MessageType = MessageType.WARNING) {
            if (isTest) println("notification: $title | $text")
            else if (mac?.show(title, text, sound = type == MessageType.WARNING) != true) {
                // Compose would drop what comes right at the start, such as the message after a crash.
                attempt { SystemTray.getSystemTray().trayIcons.first().displayMessage(title, text, type) }
            }
        }
        LaunchedEffect(Unit) {
            app.glaud.finished.collect { notify(it.recording.title, it.message, MessageType.NONE) }
        }
        LaunchedEffect(Unit) {
            app.alerts.collect {
                notify(it.title, it.text)
                jumpInDock(untilOpened = it.urgent)
            }
        }
        LaunchedEffect(Unit) {
            if (continued) notify("Glaud had to restart", "Your recording is running again.")
            snapshotFlow { crashes }.drop(1).collect { notify("Glaud had a problem", "Only the window was affected. Open it again from here.") }
        }

        val tooltip = if (trouble) "Glaud is recording no sound" else if (recording) "Glaud is recording" else "Glaud"
        Tray(status, tooltip = tooltip, onAction = { visible = true }) {
            if (recording) {
                Item("Stop recording") { app.glaud.recorder.stop() }
                Item("Mark this moment") { app.glaud.recorder.mark() }
                Item(if (paused) "Resume" else "Pause") { app.glaud.recorder.setPaused(!paused) }
            } else {
                for (kind in RecordingKind.entries) Item("Record ${kind.label.lowercase()}") { app.startRecording(kind) }
            }
            Separator()
            Item("Open Glaud") { visible = true }
            Item(if (recording) "Stop recording and quit" else "Quit", onClick = onQuit)
        }

        // A bug on a screen replaces the window with a fresh, hidden one. It must not end a recording.
        val onCrash = remember {
            WindowExceptionHandlerFactory {
                WindowExceptionHandler { e ->
                    log(e)
                    visible = false
                    crashes++
                }
            }
        }
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides onCrash) {
            key(crashes) {
                Window(
                    onCloseRequest = { visible = false }, // recording and processing carry on in the tray
                    visible = visible,
                    title = if (recording) "Glaud, recording" else "Glaud",
                    icon = status,
                    state = rememberWindowState(size = DpSize(1120.dp, 760.dp)),
                    onPreviewKeyEvent = { key -> // ahead of the text fields, which cannot do anything with a picture
                        val pasting = key.type == KeyEventType.KeyDown && key.key == Key.V && (if (CaptureHelper.isMac) key.isMetaPressed else key.isCtrlPressed)
                        pasting && app.pastePictures()
                    },
                ) {
                    if (CaptureHelper.isMac) {
                        MenuBar { Menu("Window") { Item("Close", onClick = { visible = false }, shortcut = KeyShortcut(Key.W, meta = true)) } }
                    }
                    val drop = remember {
                        object : DragAndDropTarget {
                            override fun onDrop(event: DragAndDropEvent) = app.pictures.add(event.awtTransferable)
                        }
                    }
                    RestsWhenClosed(visible) { Box(Modifier.dragAndDropTarget({ true }, drop)) { App(app.model) } }
                }
            }
        }
    }
}

/** Compose only asks whether a window is minimized. Without this, a closed one goes on following everything that changes. */
@Composable
internal fun RestsWhenClosed(visible: Boolean, content: @Composable () -> Unit) {
    val window by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val now = if (visible) maxOf(window, Lifecycle.State.CREATED) else Lifecycle.State.CREATED // read here, or nothing notices when it changes
    val owner = remember { object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) } }
    SideEffect { owner.lifecycle.currentState = now }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content)
}

/** Only on a Mac. Notifications can be off there or hidden by a Focus, and macOS asks only once whether an app may send any. */
private fun jumpInDock(untilOpened: Boolean) = attempt {
    if (Taskbar.isTaskbarSupported() && Taskbar.getTaskbar().isSupported(Taskbar.Feature.USER_ATTENTION)) {
        Taskbar.getTaskbar().requestUserAttention(true, untilOpened)
    }
}

/** The tray icon, with a dot in its corner while something is going on. It is all there is to see while the window is closed. */
internal fun iconWithDot(color: Color?): BufferedImage {
    val image = ImageIO.read(DesktopApp::class.java.getResource("/icon.png"))
    if (color == null) return image
    return BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB).also { result ->
        val drawing = result.createGraphics()
        drawing.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        drawing.drawImage(image, 0, 0, null)
        for ((size, fill) in listOf(0.56 to Color.WHITE, 0.46 to color)) {
            drawing.color = fill
            drawing.fill(Ellipse2D.Double(image.width * (0.72 - size / 2), image.height * (0.72 - size / 2), image.width * size, image.height * size))
        }
        drawing.dispose()
    }
}
