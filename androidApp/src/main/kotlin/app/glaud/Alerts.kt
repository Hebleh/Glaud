package app.glaud

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import app.glaud.data.Recording
import app.glaud.data.attempt
import app.glaud.data.formatTimestamp
import app.glaud.work.Finished

/** For the few things that cannot wait until after class. */
object Alerts {
    private const val ID = 2
    private val VIBRATION = VibrationEffect.createWaveform(longArrayOf(0, 500, 250, 500), -1)

    /** [recordingId] is what a tap continues. Without one, a tap just opens the app or gives a running recording the microphone back. */
    fun show(context: Context, title: String, text: String, recordingId: String? = null) {
        val tap = Intent(context, StartRecordingActivity::class.java).setAction(StartRecordingActivity.FIX).putExtra(StartRecordingActivity.CONTINUE, recordingId)
        context.getSystemService(NotificationManager::class.java).notify(
            ID,
            Notification.Builder(context, GlaudApp.CHANNEL_ALERT)
                .setSmallIcon(R.drawable.ic_mic).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, ID, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .build(),
        )
        // In class a phone is on silent or Do Not Disturb. Android then drops a notification's own vibration, but not an alarm's.
        attempt {
            context.getSystemService(VibratorManager::class.java).defaultVibrator
                .vibrate(VIBRATION, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        }
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)
}

fun openApp(context: Context, recordingId: String?): PendingIntent = PendingIntent.getActivity(
    context, recordingId.hashCode(),
    Intent(context, MainActivity::class.java).putExtra(MainActivity.OPEN, recordingId),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/** Shown after every recording, so that a Stop pressed by accident can be undone without unlocking the phone. */
fun notifySaved(context: Context, recording: Recording) {
    val again = Intent(context, StartRecordingActivity::class.java).setAction(recording.id).putExtra(StartRecordingActivity.CONTINUE, recording.id)
    val continueIntent = PendingIntent.getActivity(context, 0, again, PendingIntent.FLAG_IMMUTABLE)
    val text = recording.error ?: "${formatTimestamp(recording.durationMs ?: 0)} saved"
    notify(context, recording, text) { addAction(Notification.Action.Builder(null, "Continue recording", continueIntent).build()) }
}

fun notifyFinished(context: Context, finished: Finished) = notify(context, finished.recording, finished.message) { this }

private fun notify(context: Context, recording: Recording, text: String, more: Notification.Builder.() -> Notification.Builder) {
    context.getSystemService(NotificationManager::class.java).notify(
        recording.id.hashCode(),
        Notification.Builder(context, GlaudApp.CHANNEL_READY)
            .setSmallIcon(R.drawable.ic_mic).setContentTitle(recording.title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context, recording.id)).setAutoCancel(true).more().build(),
    )
}
