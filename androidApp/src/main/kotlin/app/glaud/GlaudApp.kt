package app.glaud

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import app.glaud.ai.Workload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class GlaudApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var glaud: Glaud
        private set

    override fun onCreate() {
        super.onCreate()
        glaud = Glaud(filesDir, Workload(threads = 4, contextTokens = 4_096), scope, ::SpeakerSink)
        glaud.onSendToComputer = { SyncWorker.start(this) }

        getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_RECORDING, "Recording and processing", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CHANNEL_READY, "Notes ready", NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
        scope.launch { glaud.finished.collect { notifyReady(this@GlaudApp, it) } }
        // Keeps the phone from killing the app halfway through a transcript.
        scope.launch {
            glaud.processor.jobs.map { it.isNotEmpty() }.distinctUntilChanged().collect { busy -> if (busy) GlaudService.keepProcessing(this@GlaudApp) }
        }
    }

    companion object {
        const val CHANNEL_RECORDING = "recording"
        const val CHANNEL_READY = "ready"
    }
}

val android.content.Context.glaud: Glaud get() = (applicationContext as GlaudApp).glaud
