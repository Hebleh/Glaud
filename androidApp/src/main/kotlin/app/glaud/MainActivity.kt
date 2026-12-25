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

/** What the shared screens can ask the phone to do. */
class Phone(private val context: Context) : Platform {
    lateinit var model: AppModel
    private var activity = WeakReference<MainActivity>(null)
    private val clipboard = context.getSystemService(ClipboardManager::class.java)

    /** Lends files to other apps, see the manifest. */
    private fun addressOf(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    /** Where the camera app puts a photo until it is in a recording. Not in the cache, because Android empties that when the storage is full. */
    private val photos = File(context.filesDir, "camera")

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

    override fun choosePictures() {
        activity.get()?.pickPictures()
    }

    override fun takePicture() {
        activity.get()?.takePicture()
    }

    fun newPhoto(): Uri {
        photos.mkdirs()
        val name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("'IMG_'yyyyMMdd_HHmmss'.jpg'"))
        val photo = File(photos, name)
        attempt { photo.createNewFile() } // so that the last one is always the one that the camera was opened for
        return addressOf(photo)
    }

    /** Also adds photos that did not make it earlier, such as when Android closed Glaud's window while the camera was open. */
    fun photoTaken(taken: Boolean) {
        val files = photos.listFiles().orEmpty().sorted().toMutableList()
        if (!taken) files.removeLastOrNull()?.delete()
        model.addPictures(
            files.filter { it.length() > 0 }.map { file ->
                {
                    val picture = NewPicture(file.name, file.lastModified(), file.readBytes(), onSaved = file::delete)
                    if (context.app.secondCopy.keepPhoto(file)) file.delete()
                    picture
                }
            },
        )
    }

    fun addPictures(uris: List<Uri>) = model.addPictures(uris.map { uri -> { read(uri) } })

    private fun read(uri: Uri): NewPicture {
        var name = ""
        var time: Long? = null
        attempt {
            context.contentResolver.query(uri, null, null, null, null)?.use { row ->
                fun text(column: String) = row.getColumnIndex(column).takeIf { it >= 0 }?.let(row::getString)
                fun number(column: String) = text(column)?.toLongOrNull()?.takeIf { it > 0 }
                if (!row.moveToFirst()) return@use
                name = text(OpenableColumns.DISPLAY_NAME).orEmpty()
                time = number(MediaStore.MediaColumns.DATE_TAKEN) ?: number(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    ?: number(MediaStore.MediaColumns.DATE_MODIFIED)?.times(1000)
            }
        }
        val content = context.contentResolver.openInputStream(uri) ?: throw IOException("The other app did not hand it over")
        return NewPicture(name, time, content.use { it.readBytes() })
    }

    override var canPastePictures by mutableStateOf(false)
        private set

    fun checkClipboard() {
        val copied = clipboard.primaryClipDescription
        canPastePictures = copied != null && (0 until copied.mimeTypeCount).any { copied.getMimeType(it).startsWith("image/") }
    }

    override fun pastePictures(): Boolean {
        val copied = clipboard.primaryClip ?: return false
        val uris = (0 until copied.itemCount).mapNotNull { copied.getItemAt(it).uri }
        addPictures(uris)
        return uris.isNotEmpty()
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

    private val ChatApp.packageName get() = when (this) {
        ChatApp.Gemini -> "com.google.android.apps.bard"
        ChatApp.ChatGpt -> "com.openai.chatgpt"
        ChatApp.Claude -> "com.anthropic.claude"
    }

    /**
     * Fills in the text without the clipboard, because the paste button of Google's keyboard cuts off everything after
     * 20,000 characters, and with that the instructions, without a word.
     */
    override fun openChat(text: String, app: ChatApp): String {
        if (isInstalled(app)) {
            start(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setPackage(app.packageName))
            return "${app.label} has the text now. Send it there."
        }
        copy(text)
        start(Intent(Intent.ACTION_VIEW, Uri.parse(app.url)))
        return "Copied. Hold your finger on the text box of ${app.label} and choose Paste. The button on the keyboard cuts off long texts."
    }

    /** ChatGPT refuses longer messages, and Android itself cannot pass on much more than the others get. Counted in bytes, because Chinese fills both sooner. */
    override fun takesAsText(text: String, app: ChatApp) = text.encodeToByteArray().size <= if (app == ChatApp.ChatGpt) 80_000 else 200_000

    override fun saveOrShareFile(name: String, text: String, pictures: Map<String, File>) = prepare("the notes") { folder ->
        val files = pictures.map { (pictureName, file) -> file.copyTo(File(folder, pictureName)) }
        share(listOf(fileIn(folder, name, ".md").apply { writeText(text) }) + files, "Share notes")
    }

    override fun shareForChat(name: String, pictures: PicturesForChat, app: ChatApp?, text: (String?) -> String) = prepare("the file") { folder ->
        val about = pictures.about
        // The Gemini app drops all files but the pictures, and any text that comes with them.
        val files = if (about != null && (app == null || app == ChatApp.Gemini)) {
            listOf(fileIn(folder, name, ".pdf").also { writePdf(text(PicturesForChat.IN_PLACE), pictures.originals, it) })
        } else {
            listOf(fileIn(folder, name, ".txt").apply { writeText(text(about)) }) + pictures.writeTo(folder)
        }
        if (app != null) model.message = "${app.label} has everything now. Send it there."
        share(files, "Share with a chat app", "Follow the instructions in the attached file called $name.", app)
    }

    /** The Gemini app keeps the pictures and drops whatever else comes with them, without a word. */
    override fun takesPicturesWithAudio(app: ChatApp) = app != ChatApp.Gemini

    override fun openChatWithAudio(name: String, audio: File, prompt: String, pictures: PicturesForChat?, app: ChatApp) {
        model.preparing = 0f
        prepare("the audio") { folder ->
            try {
                val file = fileIn(folder, name, ".m4a").also { exportM4a(audio, it) { done -> model.preparing = done } }
                val files = listOf(file) + pictures?.writeTo(folder).orEmpty()
                withContext(Dispatchers.Main) { copy(prompt) } // not every app takes text along with a file
                model.message = "The instructions are copied too, in case you need to paste them."
                share(files, "Send the audio to a chat app", prompt, app)
            } finally {
                model.preparing = null
            }
        }
    }

    /** Makes files in an empty folder, away from the main thread. */
    private fun prepare(what: String, make: suspend (File) -> Unit) {
        model.glaud.scope.launch(Dispatchers.IO) {
            try {
                make(File(context.cacheDir, "notes").apply { deleteRecursively(); mkdirs() })
            } catch (e: Exception) {
                model.message = "Could not prepare $what: ${e.message}"
            }
        }
    }

    private fun fileIn(folder: File, name: String, extension: String) = File(folder, name.replace(Regex("[\\\\/:*?\"<>|]"), "-") + extension)

    private fun isInstalled(app: ChatApp) = context.packageManager.getLaunchIntentForPackage(app.packageName) != null

    private fun typeOf(file: File) = when (file.extension) {
        "md" -> "text/markdown"
        "txt" -> "text/plain"
        "pdf" -> "application/pdf"
        "m4a" -> "audio/mp4"
        "png" -> "image/png"
        else -> "image/jpeg"
    }

    /** Hands files to an app of the user's choice, or straight to [app] if it is installed. */
    private suspend fun share(files: List<File>, title: String, message: String? = null, app: ChatApp? = null) {
        val uris = files.map(::addressOf)
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(typeOf(files[0])).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.putExtra(Intent.EXTRA_TEXT, message).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The share sheet passes the permission on through this.
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        // In a window of its own. Otherwise the chat would cover Glaud in the list of recent apps, just when someone wants
        // to record, and opening Glaud again would close the chat.
        val target = if (app != null && isInstalled(app)) send.setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else Intent.createChooser(send, title)
        withContext(Dispatchers.Main) { start(target) }
    }

    override fun copy(text: String) = clipboard.setPrimaryClip(ClipData.newPlainText("Glaud", text))

    private fun start(intent: Intent) {
        val activity = activity.get()?.takeIf { it.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        waiting = if (activity == null) intent else null
        if (activity == null) return
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            model.message = "No app on this phone can open that"
        }
    }
}
