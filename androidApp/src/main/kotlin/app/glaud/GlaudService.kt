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
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import app.glaud.audio.LiveRecording
import app.glaud.audio.Signal
import app.glaud.store.RecordingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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

    /** The one being worked on, or else the next. */
    private fun current(jobs: List<Job>) = jobs.find { it.progress != null } ?: jobs.firstOrNull()

    override fun onCreate() {
        super.onCreate()
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "glaud:working").apply { acquire() }
        scope.launch {
            combine(glaud.recorder.live, glaud.processor.jobs) { live, jobs ->
                Status(
                    live?.copy(level = 0f, elapsedMs = if (live.paused) live.elapsedMs else 0),
                    current(jobs)?.let { it.copy(progress = it.progress?.let { p -> (p * 20).toInt() / 20f }) },
                )
            }.distinctUntilChanged().collect { status -> if (shown != null) show(status) }
        }
        scope.launch {
            while (true) {
                watch()
                delay(1_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            null -> restarted()
            RECORD -> {
                val kind = RecordingKind.valueOf(intent.getStringExtra(KIND)!!)
                if (!record { glaud.recorder.start(kind) { MicrophoneSource(this) } }) Alerts.show(this, "Not recording", startError ?: "Open Glaud and start again.")
            }
            CONTINUE -> {
                val id = intent.getStringExtra(RECORDING)!!
                if (!record { glaud.recorder.resume(id) { MicrophoneSource(this) } }) RecoveryReceiver.askToContinue(this, id)
            }
            // Asked for from the screen, which lets Android give the microphone back if it had been muted.
            REFRESH -> glaud.recorder.live.value?.let { show(Status(it.copy(level = 0f), null), starting = true) }
            STOP -> Thread { glaud.recorder.stop() }.start() // waits for the file to be complete
            MARK -> glaud.recorder.mark()
            PAUSE -> glaud.recorder.setPaused(glaud.recorder.live.value?.paused != true)
            PROCESS -> show(Status(null, current(glaud.processor.jobs.value)), starting = true)
        }
        // Sticky: if the app dies while it is recording or transcribing, Android starts this again with a null intent.
        return if (glaud.recorder.isRecording.value || glaud.processor.jobs.value.isNotEmpty()) START_STICKY else START_NOT_STICKY
    }

    /** Returns false if nothing is being recorded. [startError] may say why. */
    private fun record(start: () -> Unit): Boolean {
        if (!show(Status(LiveRecording(""), null), starting = true)) return glaud.recorder.isRecording.value
        try {
            start()
        } catch (e: Exception) {
            startError = e.message ?: "The microphone is not available"
            show(Status(null, current(glaud.processor.jobs.value)))
        }
        if (glaud.recorder.isRecording.value) {
            Alerts.clear(this)
            RecoveryReceiver.setAlarm(this)
        }
        return glaud.recorder.isRecording.value
    }

    /** Android brought the service back after the app died. */
    private fun restarted() {
        RecoveryReceiver.recover(this)
        if (glaud.library.interrupted != null || glaud.recorder.isRecording.value) return
        glaud.resumeWork()
        val job = current(glaud.processor.jobs.value)
        show(Status(null, job), starting = job != null)
    }

    private var problemSince = 0L
    private var pausedSince = 0L
    private var alerted = false
    private var checkedAt = 0L

    /** Once a second while recording: tells the user about anything that costs them audio. */
    private fun watch() {
        val live = glaud.recorder.live.value
        if (live == null) {
            if (checkedAt != 0L) RecoveryReceiver.cancelAlarm(this)
            problemSince = 0
            pausedSince = 0
            checkedAt = 0
            alerted = false
            return
        }
        val now = SystemClock.elapsedRealtime()
        val problem = when {
            live.problem != null -> live.problem!!.message
            live.signal == Signal.Silent && !live.paused -> "No sound is coming in. A call, another app or the microphone switch may be blocking it. Tap to fix."
            else -> null
        }
        if (problem == null) {
            if (alerted) Alerts.clear(this)
            problemSince = 0
            alerted = false
        } else if (problemSince == 0L) {
            problemSince = now
        } else if (!alerted && now - problemSince > PROBLEM_MS) {
            alerted = true
            Alerts.show(this, "Check your recording", problem)
        }

        if (!live.paused) {
            pausedSince = 0
        } else if (pausedSince == 0L) {
            pausedSince = now
        } else if (now - pausedSince > PAUSED_MS) {
            pausedSince = now
            Alerts.show(this, "Recording is still paused", "Nothing is being recorded. Tap Resume in the Glaud notification to go on.")
        }

        if (checkedAt == 0L || now - checkedAt > 60_000) {
            val first = checkedAt == 0L
            checkedAt = now
            RecoveryReceiver.setAlarm(this)
            val free = glaud.library.root.usableSpace
            if (free < LOW_SPACE && (first || !lowSpaceShown)) {
                lowSpaceShown = true
                val room = if (free < 2 * BYTES_PER_HOUR) "less than two hours" else "about ${free / BYTES_PER_HOUR} hours"
                Alerts.show(this, "Storage is almost full", "There is room for $room of recording. Free up some space.")
            }
        }
    }

    private var lowSpaceShown = false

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
                        live.problem != null -> live.problem!!.message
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
            builder.setContentTitle(if (status.job?.step == Step.Summarize) "Summarizing" else "Transcribing").setContentText(title)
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
        const val RECORD = "record"
        const val STOP = "stop"
        const val MARK = "mark"
        const val PAUSE = "pause"
        private const val PROCESS = "process"
        private const val CONTINUE = "continue"
        private const val RECORDING = "recording"
        const val REFRESH = "refresh"
        private const val PROBLEM_MS = 7_000L // on top of the few seconds it takes to notice
        private const val PAUSED_MS = 3 * 60_000L
        private const val LOW_SPACE = 300L shl 20
        private const val BYTES_PER_HOUR = 15L shl 20

        /** Why the last recording could not start, for the app to show once. */
        @Volatile var startError: String? = null

        fun startRecording(context: Context, kind: RecordingKind) {
            context.startForegroundService(Intent(context, GlaudService::class.java).setAction(RECORD).putExtra(KIND, kind.name))
        }

        fun continueRecording(context: Context, id: String) {
            context.startForegroundService(Intent(context, GlaudService::class.java).setAction(CONTINUE).putExtra(RECORDING, id))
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
