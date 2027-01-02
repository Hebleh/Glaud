package app.glaud

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import app.glaud.data.Recording

/**
 * Gets an interrupted recording going again. While recording, an alarm is always set a few minutes ahead and moved on
 * by the running service. If the app and its service are gone, the alarm still arrives.
 */
class RecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = recover(context)

    companion object {
        private const val AHEAD_MS = 3 * 60_000L

        private fun alarm(context: Context) =
            PendingIntent.getBroadcast(context, 0, Intent(context, RecoveryReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)

        fun setAlarm(context: Context) = context.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + AHEAD_MS, alarm(context))

        fun cancelAlarm(context: Context) = context.getSystemService(AlarmManager::class.java).cancel(alarm(context))

        /**
         * Continues the recording that was running when the app died. Android may refuse to give an app in the background
         * the microphone, and then only a tap from the user can bring it back, so ask for that.
         */
        fun recover(context: Context) {
            val library = context.glaud.library
            if (context.glaud.recorder.isRecording.value) return
            val id = library.interrupted ?: return
            if (library.worthContinuing() == null) {
                context.glaud.endInterrupted()
                Alerts.show(context, "A recording was cut short", "Everything up to then is saved. Tap to continue it.", id)
                return
            }
            try {
                GlaudService.continueRecording(context, id)
            } catch (_: IllegalStateException) { // ForegroundServiceStartNotAllowedException
                askToContinue(context, id)
            }
        }

        /** Asks again every few minutes, until someone taps it, or until [recover] ends it because it is too old to go on. */
        fun askToContinue(context: Context, id: String) {
            Alerts.show(context, "Recording stopped. Tap to continue", "Android closed Glaud. Everything up to then is saved.", id)
            setAlarm(context)
        }
    }
}
