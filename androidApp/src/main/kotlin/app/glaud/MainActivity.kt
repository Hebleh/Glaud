package app.glaud

import app.glaud.data.attempt
import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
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
import app.glaud.picture.NewPicture
import app.glaud.picture.PicturesForChat
import app.glaud.store.ChatApp
import app.glaud.data.RecordingKind
import app.glaud.ui.App
import app.glaud.ui.AppModel
import app.glaud.ui.Obstacle
import app.glaud.ui.Platform
import app.glaud.ui.Tab
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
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
    private val pickPictures = registerForActivityResult(PickMultipleVisualMedia()) { state.phone.addPictures(it) }
    private val openCamera = registerForActivityResult(TakePicture()) { state.phone.photoTaken(it) }
    private val askForCamera = registerForActivityResult(RequestPermission()) {
        if (it) takePicture() else state.model.message = "Allow the camera in Android settings to take photos"
    }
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

    override fun onStart() {
        super.onStart()
        glaud.recorder.watched = true
    }

    override fun onStop() {
        super.onStop()
        glaud.recorder.watched = false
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
        val shared = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        val (pictures, sounds) = shared.partition { (contentResolver.getType(it) ?: intent.type).orEmpty().startsWith("image/") }
        state.phone.addPictures(pictures)
        sounds.forEach(::import)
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

    fun pickPictures() = pickPictures.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))

    /**
     * Uses the camera app of the phone. It takes the best pictures of a board at the other end of the room, and because it
     * is another app, whatever happens in it cannot harm the recording.
     */
    fun takePicture() {
        // Android only asks for this because Glaud may use the camera itself, to scan the code of a computer.
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return askForCamera.launch(Manifest.permission.CAMERA)
        try {
            openCamera.launch(state.phone.newPhoto())
        } catch (_: ActivityNotFoundException) {
            state.model.message = "This phone has no camera app"
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) state.phone.checkClipboard() // only the app in front may look
    }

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

