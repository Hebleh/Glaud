package app.glaud

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
import android.graphics.drawable.Icon
import android.os.IBinder
import android.os.PowerManager
import app.glaud.ai.Job
import app.glaud.audio.LiveRecording
import app.glaud.audio.Signal
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Keeps recording and transcribing going while the phone is locked or used for something else. */
class GlaudService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeLock: PowerManager.WakeLock? = null
    private var shown: Status? = null

    /** What the notification depends on. Leaves out the level and exact time, which change ten times a second. */
    private data class Status(val live: LiveRecording?, val job: Job?)

    override fun onCreate() {
        super.onCreate()
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "glaud:working").apply { acquire() }
        scope.launch {
            combine(glaud.recorder.live, glaud.processor.jobs) { live, jobs ->
                Status(
                    live?.copy(level = 0f, elapsedMs = if (live.paused) live.elapsedMs else 0),
                    jobs.firstOrNull()?.let { it.copy(progress = it.progress?.let { p -> (p * 20).toInt() / 20f }) },
                )
            }.distinctUntilChanged().collect { status -> if (shown != null) show(status) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            RECORD -> record(RecordingKind.valueOf(intent.getStringExtra(KIND)!!))
            STOP -> Thread { glaud.recorder.stop() }.start() // waits for the file to be complete
            MARK -> glaud.recorder.mark()
            PAUSE -> glaud.recorder.setPaused(glaud.recorder.live.value?.paused != true)
            PROCESS -> show(Status(null, glaud.processor.jobs.value.firstOrNull()), starting = true)
        }
        return START_NOT_STICKY // a recording cut short by a crash is recovered the next time the app opens
    }

    private fun record(kind: RecordingKind) {
        val starting = LiveRecording("")
        if (!show(Status(starting, null), starting = true)) return
        try {
            glaud.recorder.start(kind) { MicrophoneSource(this) }
        } catch (e: Exception) {
            startError = e.message ?: "The microphone is not available"
            show(Status(null, glaud.processor.jobs.value.firstOrNull()))
        }
    }

    /** Updates the notification, or stops the service when there is nothing left to do. */
    private fun show(status: Status, starting: Boolean = false): Boolean {
        val idle = status.live == null && status.job == null
        if (idle && !starting) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return false
        }
        val type = if (status.live != null) FOREGROUND_SERVICE_TYPE_MICROPHONE else FOREGROUND_SERVICE_TYPE_DATA_SYNC
        val notification = notificationFor(status)
        try {
            val sameType = !starting && shown?.let { (it.live != null) == (status.live != null) } == true
            if (sameType) getSystemService(NotificationManager::class.java).notify(ID, notification) else startForeground(ID, notification, type)
        } catch (e: SecurityException) { // no microphone permission
            startError = "Allow the microphone to record"
            stopSelf()
            return false
        } catch (_: ForegroundServiceStartNotAllowedException) {
            stopSelf()
            return false
        }
        shown = status
        RecordTile.refresh(this)
        if (idle) show(status) // the work finished before the service was up
        return true
    }

    private fun notificationFor(status: Status): Notification {
        val builder = Notification.Builder(this, GlaudApp.CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentIntent(openApp(this, null))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        val live = status.live
        if (live != null) {
            val elapsed = glaud.recorder.live.value?.elapsedMs ?: 0
            builder.setContentTitle(if (live.paused) "Paused at ${formatTimestamp(live.elapsedMs)}" else "Recording")
                .setContentText(
                    when {
                        live.paused -> "Nothing is being recorded"
                        live.signal == Signal.Silent -> "No sound is coming in. A call or another app may be using the microphone."
                        live.signal == Signal.Quiet -> "The voice is very quiet. Move closer if you can."
                        live.markCount > 0 -> "${live.markCount} marked"
                        else -> "Tap Mark when something matters"
                    },
                )
                .setUsesChronometer(!live.paused).setShowWhen(!live.paused).setWhen(System.currentTimeMillis() - elapsed)
                .addAction(action("Mark", MARK)).addAction(action(if (live.paused) "Resume" else "Pause", PAUSE)).addAction(action("Stop", STOP))
        } else {
            val title = status.job?.let { glaud.library.get(it.recordingId)?.title }
            builder.setContentTitle("Working on your notes").setContentText(title)
                .setProgress(100, ((status.job?.progress ?: 0f) * 100).toInt(), status.job?.progress == null)
        }
        return builder.build()
    }

    private fun action(label: String, action: String): Notification.Action {
        val intent = PendingIntent.getService(this, action.hashCode(), Intent(this, GlaudService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_mic), label, intent).build()
    }

    /** Android allows background processing for six hours a day. Unfinished work continues when the app is opened. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.release()
        RecordTile.refresh(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val ID = 1
        private const val KIND = "kind"
        const val RECORD = "record"
        const val STOP = "stop"
        const val MARK = "mark"
        const val PAUSE = "pause"
        private const val PROCESS = "process"

        /** Why the last recording could not start, for the app to show once. */
        @Volatile var startError: String? = null

        fun startRecording(context: Context, kind: RecordingKind) {
            context.startForegroundService(Intent(context, GlaudService::class.java).setAction(RECORD).putExtra(KIND, kind.name))
        }

        fun send(context: Context, action: String) {
            context.startService(Intent(context, GlaudService::class.java).setAction(action))
        }

        fun keepProcessing(context: Context) {
            try {
                context.startForegroundService(Intent(context, GlaudService::class.java).setAction(PROCESS))
            } catch (_: ForegroundServiceStartNotAllowedException) {
                // The app is in the background. Work continues for as long as Android lets it.
            }
        }
    }
}

fun openApp(context: Context, recordingId: String?): PendingIntent = PendingIntent.getActivity(
    context, recordingId.hashCode(),
    Intent(context, MainActivity::class.java).putExtra(MainActivity.OPEN, recordingId),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

fun notifyReady(context: Context, recording: Recording) {
    context.getSystemService(NotificationManager::class.java).notify(
        recording.id.hashCode(),
        Notification.Builder(context, GlaudApp.CHANNEL_READY)
            .setSmallIcon(R.drawable.ic_mic).setContentTitle(recording.title).setContentText("Your notes are ready.")
            .setContentIntent(openApp(context, recording.id)).setAutoCancel(true).build(),
    )
}
