package app.glaud

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.glaud.audio.OggOpusReader
import app.glaud.store.RecordingKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Records the way a class would be recorded: started from the app, then left alone with the screen off. */
@RunWith(AndroidJUnit4::class)
class RecordingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val glaud = context.glaud

    private fun shell(command: String) = instrumentation.uiAutomation.executeShellCommand(command).use {
        java.io.FileInputStream(it.fileDescriptor).readBytes().decodeToString()
    }

    private fun waitFor(what: String, seconds: Long = 15, condition: suspend () -> Unit) = runBlocking {
        try {
            withTimeout(seconds * 1_000) { condition() }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    @Before
    fun setUp() {
        for (permission in listOf("RECORD_AUDIO", "POST_NOTIFICATIONS")) shell("pm grant app.glaud android.permission.$permission")
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        glaud.library.updateSettings { it.copy(transcribeAutomatically = false, computer = null) }
    }

    @After
    fun tearDown() {
        glaud.recorder.stop()
        shell("input keyevent KEYCODE_WAKEUP")
    }

    private suspend fun elapsed(atLeast: Long) = glaud.recorder.live.first { (it?.elapsedMs ?: 0) >= atLeast }

    private fun notificationTitle() = context.getSystemService(NotificationManager::class.java)
        .activeNotifications.firstOrNull { it.id == 1 }?.notification?.extras?.getString("android.title")

    @Test
    fun keepsRecordingInTheBackgroundWithTheScreenOff() {
        val before = glaud.library.items.value.size
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(1_500)
        GlaudService.startRecording(context, RecordingKind.Class)
        waitFor("recording to start") { elapsed(1_000) }
        shell("input keyevent KEYCODE_HOME")
        shell("input keyevent KEYCODE_SLEEP")
        val asleepAt = glaud.recorder.live.value!!.elapsedMs
        waitFor("recording to go on with the screen off") { elapsed(asleepAt + 6_000) }
        assertEquals("Recording", notificationTitle())

        GlaudService.send(context, GlaudService.MARK) // the notification buttons
        waitFor("the mark") { glaud.recorder.live.first { it?.markCount == 1 } }
        GlaudService.send(context, GlaudService.PAUSE)
        waitFor("the pause") { glaud.recorder.live.first { it?.paused == true } }
        GlaudService.send(context, GlaudService.PAUSE)
        waitFor("the resume") { glaud.recorder.live.first { it?.paused == false } }
        GlaudService.send(context, GlaudService.STOP)
        waitFor("the recording to stop") { glaud.recorder.isRecording.first { !it } }

        assertEquals(before + 1, glaud.library.items.value.size)
        val recording = glaud.library.items.value.first().recording
        val length = OggOpusReader.durationMs(glaud.library.audioFile(recording.id))
        assertTrue("only $length ms were saved", length >= asleepAt + 6_000)
        assertEquals(1, recording.marks.size)
        Thread.sleep(1_000)
        assertEquals("the service should be gone", null, notificationTitle())
        glaud.library.delete(recording.id)
    }

    @Test
    fun tileActivityStartsARecording() {
        context.startActivity(Intent(context, StartRecordingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("recording to start") { elapsed(1_500) }
        glaud.recorder.stop()
        glaud.library.delete(glaud.library.items.value.first().recording.id)
    }
}
