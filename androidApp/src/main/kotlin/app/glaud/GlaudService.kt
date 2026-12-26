package app.glaud

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import app.glaud.audio.Signal
import app.glaud.data.Mark
import app.glaud.data.RecordingKind
import app.glaud.data.formatTimestamp
import app.glaud.recording.LiveRecording
import app.glaud.recording.Problem
import app.glaud.recording.RecordingWatch
import app.glaud.work.Job
import app.glaud.work.Step
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Keeps recording and transcribing going while the phone is locked or used for something else. */
class GlaudService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeLock: PowerManager.WakeLock? = null
    private var shown: Status? = null
    private var lastStart = 0
    private var ending: kotlinx.coroutines.Job? = null

    /** What the notification depends on. Leaves out the level and exact time, which change ten times a second. */
    private data class Status(val live: LiveRecording?, val job: Job?, val blocked: Boolean = false)

    /** True while the phone is set to stop Glaud in the background. Android does not say so, and the microphone goes silent seconds later. */
    private val blocked = MutableStateFlow(false)

    private fun status(live: LiveRecording? = glaud.recorder.live.value, jobs: List<Job> = glaud.processor.jobs.value) = Status(
        live?.copy(level = 0f, elapsedMs = if (live.paused) live.elapsedMs else 0),
        // The one being worked on, or else the next.
        jobs.find { it.progress != null } ?: jobs.firstOrNull(),
        blocked.value,
    )

    override fun onCreate() {
        super.onCreate()
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "glaud:working").apply { acquire() }
        scope.launch {
            combine(glaud.recorder.live, glaud.processor.jobs, blocked) { live, jobs, _ -> status(live, jobs) }
                .distinctUntilChanged().collect { status -> if (shown != null) show(status) }
        }
        scope.launch {
            while (true) {
                watch()
                delay(1_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        val recording = glaud.recorder.isRecording.value
        when (intent?.action) {
            RECORD -> {
                val kind = RecordingKind.valueOf(intent.getStringExtra(KIND)!!)
                val folder = glaud.library.folders.find(intent.getStringExtra(FOLDER))
                if (!record { glaud.recorder.start(kind, folder) { MicrophoneSource(this) } }) Alerts.show(this, "Not recording", startError ?: "Open Glaud and start again.")
            }
            CONTINUE -> {
                val id = intent.identifier!!
                if (!record { glaud.recorder.resume(id) { MicrophoneSource(this) } }) RecoveryReceiver.askToContinue(this, id)
            }
            // Asked for from the screen, which lets Android give the microphone back if it had been muted.
            REFRESH -> if (recording) show(status(), starting = true)
            PROCESS -> show(status(), starting = true)
            STOP -> if (recording) Thread { glaud.recorder.stop() }.start() /* waits for the file to be complete */ else stoppedTooLate()
            MARK -> if (recording) glaud.recorder.mark() else restarted()
            PAUSE -> if (recording) glaud.recorder.setPaused(glaud.recorder.live.value?.paused != true) else restarted()
            else -> restarted()
        }
        val busy = glaud.recorder.isRecording.value || glaud.processor.jobs.value.isNotEmpty()
        if (!busy) stopSelf(startId)
        // Sticky: if the app dies while it is recording or transcribing, Android starts this again with a null intent.
        return if (busy) START_STICKY else START_NOT_STICKY
    }

    /** Returns false if nothing is being recorded. [startError] may say why. */
    private fun record(start: () -> Unit): Boolean {
        if (!show(Status(LiveRecording(""), null), starting = true)) return glaud.recorder.isRecording.value
        try {
            start()
        } catch (e: Exception) {
            startError = e.message ?: "The microphone is not available"
            show(status(live = null))
        }
        if (glaud.recorder.isRecording.value) Alerts.clear(this)
        return glaud.recorder.isRecording.value
    }

    /** Someone pressed Stop in the moment after the app died, so the recording must not come back by itself. */
    private fun stoppedTooLate() {
        val recording = glaud.endInterrupted() ?: return
        RecoveryReceiver.cancelAlarm(this)
        Alerts.clear(this)
        glaud.onRecorded(recording)
    }

    /** Android brought the service back after the app died. If someone presses Mark or Pause in that moment, only that arrives. */
    private fun restarted() {
        RecoveryReceiver.recover(this)
        if (glaud.library.interrupted != null || glaud.recorder.isRecording.value) return
        glaud.resumeWork()
        val status = status(live = null)
        if (status.job != null) show(status, starting = true)
    }

    private val watch by lazy {
        RecordingWatch(
            silenceMs = 7_000, silence = "No sound is coming in. A call, another app or the microphone switch may be blocking it. Tap to fix.",
            freeBytes = { glaud.library.root.usableSpace }, clear = { Alerts.clear(this) },
        ) { title, text -> Alerts.show(this, title, text) }
    }
    private var alarmAt = 0L

    /** Once a second. */
    private fun watch() {
        val live = glaud.recorder.live.value
        blocked.value = live != null && foregroundServiceType == 0
        watch.check(
            live,
            blocked = if (blocked.value) "This phone is set to stop Glaud in the background. Nothing more is recorded once you leave the app. Tap to fix." else null,
            onCall = live != null && getSystemService(AudioManager::class.java).mode >= AudioManager.MODE_IN_CALL,
        )
        val now = SystemClock.elapsedRealtime()
        if (live != null && now - alarmAt > 60_000) {
            alarmAt = now
            RecoveryReceiver.setAlarm(this)
        } else if (live == null && alarmAt != 0L) {
            alarmAt = 0
            RecoveryReceiver.cancelAlarm(this)
        }
    }

    /** Updates the notification, or stops the service when there is nothing left to do. */
    private fun show(status: Status, starting: Boolean = false): Boolean {
        val idle = status.live == null && status.job == null
        ending?.cancel()
        ending = if (idle) end() else null
        val type = if (status.live != null) FOREGROUND_SERVICE_TYPE_MICROPHONE else FOREGROUND_SERVICE_TYPE_DATA_SYNC
        val notification = notificationFor(status)
        try {
            val sameType = !starting && shown?.let { (it.live != null) == (status.live != null) } == true
            if (sameType) getSystemService(NotificationManager::class.java).notify(ID, notification) else startForeground(ID, notification, type)
        } catch (_: SecurityException) { // no permission, or started from the background
            if (glaud.recorder.isRecording.value) return false // never let go of a recording because of a notification
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) startError = "Allow Glaud to use the microphone in Android settings."
            stopSelf()
            return false
        } catch (_: ForegroundServiceStartNotAllowedException) {
            if (glaud.recorder.isRecording.value) return false
            stopSelf()
            return false
        }
        shown = status
        RecordTile.refresh(this)
        return true
    }

    /** The transcript starts a moment after the recording ends, and a service that is gone may not be allowed to come back by itself. */
    private fun end() = scope.launch {
        delay(2_000)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStart) // unless the next recording is already on its way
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
            val silent = live.signal == Signal.Silent || live.problem == Problem.Microphone
            val running = !live.paused && !status.blocked && !silent
            builder.setContentTitle(
                when {
                    live.paused -> "Paused at ${formatTimestamp(live.elapsedMs)}"
                    status.blocked -> "Recording only while Glaud is open"
                    silent -> "No sound"
                    else -> "Recording"
                },
            )
                .setContentText(
                    when {
                        live.paused -> "Nothing is being recorded"
                        status.blocked -> "Tap to let it run in the background"
                        live.problem != null -> live.problem!!.message
                        silent -> "A call or another app may be using the microphone"
                        live.signal == Signal.Quiet -> "The voice is very quiet. Move closer if you can."
                        live.markCount > 0 -> "${live.markCount} marked"
                        else -> "Tap Mark when something matters"
                    },
                )
                .setUsesChronometer(running).setShowWhen(running).setWhen(System.currentTimeMillis() - elapsed)
                .addAction(action("Mark", MARK)).addAction(action(if (live.paused) "Resume" else "Pause", PAUSE)).addAction(action("Stop", STOP))
        } else {
            val title = status.job?.let { glaud.library.get(it.recordingId)?.title }
            builder.setContentTitle(if (status.job == null) "Finishing" else if (status.job.step == Step.Summarize) "Summarizing" else "Transcribing").setContentText(title)
                .setProgress(100, ((status.job?.progress ?: 0f) * 100).toInt(), status.job?.progress == null)
        }
        return builder.build()
    }

    private fun action(label: String, action: String): Notification.Action {
        val intent = PendingIntent.getService(this, action.hashCode(), Intent(this, GlaudService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_mic), label, intent).build()
    }

    /** Android allows background processing for six hours a day. Unfinished work continues when the app is opened. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        if (!glaud.recorder.isRecording.value) stopSelf()
    }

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
        private const val FOLDER = "folder"
        const val RECORD = "record"
        const val STOP = "stop"
        const val MARK = "mark"
        const val PAUSE = "pause"
        private const val PROCESS = "process"
        private const val CONTINUE = "continue"
        const val REFRESH = "refresh"

        /** Why the last recording could not start, for the app to show once. */
        @Volatile var startError: String? = null

        fun startRecording(context: Context, kind: RecordingKind, folder: String? = null) {
            context.startForegroundService(Intent(context, GlaudService::class.java).setAction(RECORD).putExtra(KIND, kind.name).putExtra(FOLDER, folder))
        }

        fun toContinue(context: Context, id: String): Intent = Intent(context, GlaudService::class.java).setAction(CONTINUE).setIdentifier(id)

        fun continueRecording(context: Context, id: String) {
            context.startForegroundService(toContinue(context, id))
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
