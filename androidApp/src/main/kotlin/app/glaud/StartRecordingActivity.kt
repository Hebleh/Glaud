package app.glaud

import android.Manifest
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Goes on with a recording or gets it the microphone back, for a tap on a warning. There is nothing to see, but Android only
 * gives the microphone to something on the screen.
 */
class StartRecordingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
