package app.glaud

import android.Manifest
import android.app.ActivityManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Starts and stops a recording from Quick Settings, without unlocking or opening the app. */
class RecordTile : TileService() {
    override fun onStartListening() {
        val recording = glaud.recorder.isRecording.value
        qsTile?.apply {
            state = if (recording) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            subtitle = if (recording) "Tap to stop" else glaud.library.settings.value.defaultKind.label
            updateTile()
        }
    }

    override fun onClick() {
        val live = glaud.recorder.live.value
        when {
            live == null -> startActivityAndCollapse(PendingIntent.getActivity(this, 0, Intent(this, StartRecordingActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            live.elapsedMs > 2_000 -> GlaudService.send(this, GlaudService.STOP) // a double tap must not stop what it just started
        }
    }

    companion object {
        fun refresh(context: Context) = requestListeningState(context, ComponentName(context, RecordTile::class.java))
    }
}

/** See the manifest for why this exists. */
class StartRecordingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val id = intent.getStringExtra(CONTINUE)
            val recording = id != null || intent.action != FIX
            startActivity(Intent(this, MainActivity::class.java).setAction(if (recording) MainActivity.RECORD else null).putExtra(CONTINUE, id))
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        val id = intent.getStringExtra(CONTINUE)
        val fixing = intent.action == FIX
        when {
            glaud.recorder.isRecording.value -> GlaudService.send(this, GlaudService.REFRESH)
            id != null -> GlaudService.continueRecording(this, id)
            fixing -> Unit
            else -> GlaudService.startRecording(this, glaud.library.settings.value.defaultKind)
        }
        // There it says what else has to change, if anything does.
        if (fixing && (id == null || getSystemService(ActivityManager::class.java).isBackgroundRestricted)) startActivity(Intent(this, MainActivity::class.java))
        lifecycleScope.launch {
            withTimeoutOrNull(3_000) { glaud.recorder.isRecording.first { it } }
            finish()
        }
    }

    companion object {
        /** Id of a recording to add to. */
        const val CONTINUE = "continue"

        /** From an alert: never starts a new recording. */
        const val FIX = "fix"
    }
}
