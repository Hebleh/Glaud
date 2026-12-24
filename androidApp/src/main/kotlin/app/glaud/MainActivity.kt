package app.glaud

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.glaud.store.ChatApp
import app.glaud.store.RecordingKind
import app.glaud.ui.App
import app.glaud.ui.AppModel
import app.glaud.ui.Obstacle
import app.glaud.ui.Platform
import app.glaud.ui.Tab
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.File
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps the screen state when the phone rotates or switches to dark mode. */
class ScreenState(app: GlaudApp) : ViewModel() {
    val phone = Phone(app)
    val model = AppModel(app.glaud, phone).also { phone.model = it }

    /** What to record as soon as the phone allows Glaud to use the microphone. */
    var onceAllowed: () -> Unit = {}
}

class MainActivity : ComponentActivity() {
    private val state: ScreenState by viewModels { viewModelFactory { initializer { ScreenState(application as GlaudApp) } } }
    private val askForMicrophone = registerForActivityResult(RequestMultiplePermissions()) {
        if (hasMicrophone()) record(state.onceAllowed) else state.model.message = "Allow the microphone in Android settings to record"
    }
    private val pickAudio = registerForActivityResult(OpenMultipleDocuments()) { it.forEach(::import) }
    private val scan = registerForActivityResult(ScanContract()) { result -> result.contents?.let(state.model::pair) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BackHandler(enabled = state.model.openRecording != null || state.model.tab != Tab.Recordings) { state.model.back() }
            App(state.model)
        }
        if (savedInstanceState == null) handle(intent)
        RecoveryReceiver.recover(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        state.phone.onScreen(this)
        // Only an app on screen can get the microphone back, in case Android had taken it away.
        if (glaud.recorder.isRecording.value) GlaudService.send(this, GlaudService.REFRESH)
        val waiting = glaud.library.items.value.any { it.recording.sendToComputer }
        if (waiting) SyncWorker.start(this) // no need to wait for the next automatic attempt
    }

    private fun handle(intent: Intent) {
        intent.getStringExtra(OPEN)?.let(state.model::open)
        if (intent.action == Intent.ACTION_SEND) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let(::import)
        // Other apps can send this too, so it only ever leads to Android's question.
        if (intent.action == RECORD && !hasMicrophone()) {
            val id = intent.getStringExtra(StartRecordingActivity.CONTINUE)
            val app = applicationContext
            record { if (id != null) GlaudService.continueRecording(app, id) else GlaudService.startRecording(app, glaud.library.settings.value.defaultKind) }
        }
    }

    private fun hasMicrophone() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Asks for the microphone first if needed, which is every time for someone who picked "Only this time". */
    fun record(start: () -> Unit) {
        if (!hasMicrophone()) {
            state.onceAllowed = start
            askForMicrophone.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
            return
        }
        start()
        lifecycleScope.launch {
            delay(1_000)
            GlaudService.startError?.let { state.model.message = it }
            GlaudService.startError = null
        }
    }

    fun pickAudio() = pickAudio.launch(arrayOf("audio/*", "video/*"))

    fun scan() = scan.launch(
        ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setOrientationLocked(false).setPrompt("Scan the code shown in Glaud on your computer"),
    )

    private fun import(uri: Uri) {
        val app = applicationContext
        glaud.scope.launch(Dispatchers.IO) {
            try {
                val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }?.substringBeforeLast('.') ?: "Imported audio"
                app.glaud.import(name) { importAudio(app, uri, it) }
            } catch (e: Exception) {
                state.model.message = "Could not import that: ${e.message}"
            }
        }
    }

    companion object {
        const val OPEN = "open"
        const val RECORD = "record"
    }
}

/** What the shared screens can ask the phone to do. */
class Phone(private val context: Context) : Platform {
    lateinit var model: AppModel
    private var activity = WeakReference<MainActivity>(null)

    /** Something to open that became ready while the app was not on screen, when Android would have ignored it. */
    private var waiting: Intent? = null
    private val power = context.getSystemService(PowerManager::class.java)

    override val isPhone = true
    override var obstacles by mutableStateOf(emptyList<Obstacle>())
        private set

    fun onScreen(activity: MainActivity) {
        this.activity = WeakReference(activity)
        obstacles = findObstacles()
        waiting?.let(::start)
    }

    override fun startRecording(kind: RecordingKind) {
        activity.get()?.record { GlaudService.startRecording(context, kind) }
    }

    override fun continueRecording(id: String) {
        activity.get()?.record { GlaudService.continueRecording(context, id) }
    }

    override fun importAudio() {
        activity.get()?.pickAudio()
    }

    override fun scanPairingCode() {
        activity.get()?.scan()
    }

    @SuppressLint("BatteryLife") // recording a whole class with the screen off is what this app is for
    private fun findObstacles() = buildList {
        val glaud = Uri.parse("package:${context.packageName}")
        if (context.getSystemService(ActivityManager::class.java).isBackgroundRestricted) {
            add(
                Obstacle("This phone is set to stop Glaud in the background, so a recording ends when you leave the app. Allow background use under Battery.", "Open settings") {
                    start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, glaud))
                },
            )
        } else if (!power.isIgnoringBatteryOptimizations(context.packageName)) {
            add(
                Obstacle("This phone may stop Glaud to save battery, which would cut a recording short.", "Let Glaud run in the background") {
                    start(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, glaud))
                },
            )
        }
        val asked = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED // both at once
        if (asked && !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            add(
                Obstacle("Glaud cannot tell you when a recording is in trouble, because its notifications are off.", "Turn them on") {
                    start(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                },
            )
        }
    }

    override fun openChat(text: String, app: ChatApp) {
        copy(text)
        val packageName = when (app) {
            ChatApp.Gemini -> "com.google.android.apps.bard"
            ChatApp.ChatGpt -> "com.openai.chatgpt"
            ChatApp.Claude -> "com.anthropic.claude"
        }
        start(context.packageManager.getLaunchIntentForPackage(packageName) ?: Intent(Intent.ACTION_VIEW, Uri.parse(app.url)))
    }

    override fun saveOrShareFile(name: String, text: String) = model.change {
        share(newFile(name, ".md").apply { writeText(text) }, "text/markdown", "Share notes")
    }

    override fun shareForChat(name: String, text: String, app: ChatApp) = model.change {
        share(newFile(name, ".txt").apply { writeText(text) }, "text/plain", "Share with a chat app", "Follow the instructions at the top of the attached file.")
    }

    override fun openChatWithAudio(name: String, audio: File, prompt: String, app: ChatApp) {
        model.preparing = 0f
        model.glaud.scope.launch(Dispatchers.IO) {
            try {
                val file = newFile(name, ".m4a").also { exportM4a(audio, it) { done -> model.preparing = done } }
                withContext(Dispatchers.Main) {
                    copy(prompt) // not every app takes text along with a file
                    model.message = "The instructions are copied too, in case you need to paste them."
                    share(file, "audio/mp4", "Send the audio to a chat app", prompt)
                }
            } catch (e: Exception) {
                model.message = "Could not prepare the audio: ${e.message}"
            } finally {
                model.preparing = null
            }
        }
    }

    private fun newFile(name: String, extension: String): File {
        val folder = File(context.cacheDir, "notes").apply { deleteRecursively(); mkdirs() }
        return File(folder, name.replace(Regex("[\\\\/:*?\"<>|]"), "-") + extension)
    }

    private fun share(file: File, type: String, title: String, message: String? = null) {
        val uri = FileProvider.getUriForFile(context, "app.glaud.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, message)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri) // the share sheet passes the permission on through this
        start(Intent.createChooser(send, title))
    }

    override fun copy(text: String) = context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Glaud", text))

    private fun start(intent: Intent) {
        val activity = activity.get()?.takeIf { it.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        waiting = if (activity == null) intent else null
        if (activity == null) return
        try {
            activity.startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            model.message = "No app on this phone can open that"
        }
    }
}
