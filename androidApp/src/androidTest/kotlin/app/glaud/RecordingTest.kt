package app.glaud

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.data.RecordingKind
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        glaud.library.updateSettings { it.copy(computer = null) }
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
        assertNotNull("the notification", notificationTitle())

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
        waitFor("the service to be gone", seconds = 5) { while (notificationTitle() != null) kotlinx.coroutines.delay(100) }
        glaud.library.delete(recording.id)
    }

    private fun startFromTheApp() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(1_500)
        GlaudService.startRecording(context, RecordingKind.Class)
        waitFor("recording to start") { elapsed(1_500) }
    }

    @Test
    fun crashesElsewhereDoNotStopTheRecording() {
        startFromTheApp()
        val id = glaud.recorder.live.value!!.id
        val main = Handler(Looper.getMainLooper())
        repeat(3) {
            main.post { error("a bug in a screen, on purpose") }
            Thread { error("a bug in the background, on purpose") }.start()
            val now = glaud.recorder.live.value!!.elapsedMs
            waitFor("recording to go on after crash $it") { elapsed(now + 1_500) }
        }
        // The app still answers, so it can be opened and stopped as usual.
        GlaudService.send(context, GlaudService.STOP)
        waitFor("the recording to stop") { glaud.recorder.isRecording.first { !it } }
        assertTrue(OggOpusReader.durationMs(glaud.library.audioFile(id)) >= 6_000)
        glaud.library.delete(id)
        glaud.library.deleteForever(id)
    }

    @Test
    fun continuesAStoppedRecordingAndKeepsASecondCopy() {
        startFromTheApp()
        val id = glaud.recorder.live.value!!.id
        val copies = (context.applicationContext as GlaudApp).secondCopy
        fun stopAndMeasure(): Long {
            GlaudService.send(context, GlaudService.STOP)
            waitFor("the recording to stop") { glaud.recorder.isRecording.first { !it } }
            val audio = glaud.library.audioFile(id)
            waitFor("the second copy") { while (copies.find(id)?.second != audio.length()) kotlinx.coroutines.delay(100) }
            return OggOpusReader.durationMs(audio)
        }
        val first = stopAndMeasure()
        GlaudService.continueRecording(context, id)
        waitFor("recording to continue") { elapsed(first + 1_500) }
        val second = stopAndMeasure()
        assertTrue("$first ms, then $second ms", second >= first + 1_500)
        assertEquals(second, glaud.library.get(id)?.durationMs)
        assertEquals(1, glaud.library.get(id)?.gaps?.size)

        glaud.library.delete(id)
        assertNotNull("deleting can be undone, so the copy stays", copies.find(id))
        glaud.library.deleteForever(id)
        assertNull(copies.find(id))
    }

    /** As after a move to another phone, where Android no longer knows whose the earlier copies are. */
    @Test
    fun doesNotCopyAgainAndAgainIfTheNameIsTaken() {
        val copies = (context.applicationContext as GlaudApp).secondCopy
        val folder = "/sdcard/Recordings/Glaud"
        val id = glaud.library.create(RecordingKind.Note).id
        shell("mkdir -p $folder")
        shell("touch $folder/$id.ogg")
        try {
            OggOpusWriter(glaud.library.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE)) }
            glaud.library.update(id) { it.copy(durationMs = 1_000) }
            repeat(3) { copies.update() }
            assertEquals("the one of before, and one that Glaud made", 2, shell("ls $folder").lines().count { it.startsWith(id) })
            glaud.library.delete(id)
            glaud.library.deleteForever(id)
            assertNull(copies.find(id))
            assertEquals(1, shell("ls $folder").lines().count { it.startsWith(id) })
        } finally {
            shell("rm $folder/$id.ogg")
        }
    }

    @Test
    fun exportsAudioThatOtherAppsCanPlay() {
        val opus = File(context.cacheDir, "tone.opus")
        val m4a = File(context.cacheDir, "tone.m4a")
        val back = File(context.cacheDir, "back.opus")
        try {
            OggOpusWriter(opus).use { it.write(ShortArray(SAMPLE_RATE * 65) { i -> (8_000 * sin(i * 0.2)).toInt().toShort() }) }
            exportM4a(opus, m4a)
            importAudio(context, Uri.fromFile(m4a), back)
            assertEquals(65_000.0, OggOpusReader.durationMs(back).toDouble(), 250.0)
            val loudest = OggOpusReader(back, 30_000).use { it.read()!!.maxOf { sample -> abs(sample.toInt()) } }
            assertTrue("loudness was $loudest", loudest in 6_000..10_000)
        } finally {
            listOf(opus, m4a, back).forEach(File::delete)
        }
    }

    @Test
    fun startsARecordingWithoutTheWindow() {
        context.startActivity(Intent(context, StartRecordingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("recording to start") { elapsed(1_500) }
        glaud.recorder.stop()
        glaud.library.delete(glaud.library.items.value.first().recording.id)
    }
}
