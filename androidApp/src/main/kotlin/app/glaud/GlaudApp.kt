package app.glaud

import android.app.ActivityManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Looper
import android.util.Log
import app.glaud.store.ModelState
import java.io.File
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class GlaudApp : Application() {
    // A failure in one job must not take down the app, which may be recording.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e("Glaud", "A background job failed", e) })
    lateinit var secondCopy: SecondCopy
        private set

    lateinit var capacity: PhoneCapacity
        private set

    lateinit var glaud: Glaud
        private set

    override fun onCreate() {
        super.onCreate()
        val memory = ActivityManager.MemoryInfo().also(getSystemService(ActivityManager::class.java)::getMemoryInfo).totalMem
        capacity = PhoneCapacity(this, scope)
        glaud = Glaud(filesDir, Device(isPhone = true, threads = 4, memory, File(applicationInfo.nativeLibraryDir), capacity.now), scope, ::SpeakerSink)
        glaud.recorder.watched = { capacity.now.value.inFront }
        secondCopy = SecondCopy(this, glaud.library)
        glaud.onSendToComputer = { SyncWorker.start(this) }
        glaud.onRecorded = { recording ->
            notifySaved(this, recording)
            scope.launch(Dispatchers.IO) {
                secondCopy.update()
                glaud.library.reserveSpace()
            }
        }
        glaud.recorder.onProblem = { Alerts.show(this, "Check your recording", it) }
        glaud.library.onDeletedForever = secondCopy::delete

        surviveCrashes()

        getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_RECORDING, "Recording and processing", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CHANNEL_READY, "Recordings and notes", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) },
                NotificationChannel(CHANNEL_ALERT, "Recording problems", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) },
            ),
        )
        scope.launch(Dispatchers.IO) {
            glaud.library.emptyOldTrash()
            glaud.library.reserveSpace()
            secondCopy.update()
        }
        scope.launch { glaud.speechModel.state.map { it == ModelState.Ready }.distinctUntilChanged().collect { glaud.resumeWork() } }
        scope.launch { glaud.library.settings.map { it.keepSecondCopy }.distinctUntilChanged().collect { secondCopy.update() } }
        scope.launch { glaud.finished.collect { notifyFinished(this@GlaudApp, it) } }
        // Keeps the phone from killing the app halfway through a transcript. While recording, the service is there already.
        scope.launch { glaud.processor.isBusy.collect { busy -> if (busy && !glaud.recorder.isRecording.value) GlaudService.keepProcessing(this@GlaudApp) } }
        scope.launch {
            combine(glaud.processor.jobs, capacity.now) { jobs, now -> jobs.filterNot(now::allows).minOfOrNull { it.step } }
                .distinctUntilChanged().collect { first -> if (first != null) WaitingWorker.waitFor(this@GlaudApp, first) }
        }
    }

    /**
     * While recording, a bug anywhere else only closes the screen it happened on. The recorder has its own threads and
     * does not notice. Without this, Android would end the app, and after two crashes in a row not bring it back.
     */
    private fun surviveCrashes() {
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        fun handle(thread: Thread, e: Throwable) {
            if (!glaud.recorder.isRecording.value) usual?.uncaughtException(thread, e)
            Log.e("Glaud", "Carrying on with the recording after a crash", e)
        }
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            handle(thread, e)
            if (thread != mainLooper.thread) return@setDefaultUncaughtExceptionHandler
            while (true) {
                attempt { getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() } }
                try {
                    Looper.loop()
                } catch (e: Throwable) {
                    handle(thread, e)
                }
            }
        }
    }

    companion object {
        const val CHANNEL_RECORDING = "recording"
        const val CHANNEL_READY = "ready"
        const val CHANNEL_ALERT = "alert"
    }
}

val android.content.Context.app: GlaudApp get() = applicationContext as GlaudApp
val android.content.Context.glaud: Glaud get() = app.glaud
