package app.glaud.recording

import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SilentSource
import app.glaud.data.RecordingKind
import app.glaud.store.Library
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class RecorderTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val scope = CoroutineScope(Dispatchers.Default)

    @AfterTest
    fun cleanUp() {
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    @Test
    fun recordsMarksAndSavesToTheLibrary() = runBlocking {
        val library = Library(root)
        val saved = ArrayList<String>()
        val recorder = Recorder(library, scope) { saved += it.id }
        recorder.start(RecordingKind.Class) { SilentSource() }
        recorder.start(RecordingKind.Meeting) { error("a second recording must not start") }
        withTimeout(30_000) { recorder.live.first { (it?.elapsedMs ?: 0) >= 1_200 } }
        recorder.mark("exam")
        recorder.stop()
        withTimeout(30_000) { recorder.isRecording.first { !it } }
        val recording = library.items.value.single().recording
        assertEquals(listOf(recording.id), saved)
        assertTrue(recording.marks.single().atMs >= 1_200)
        assertTrue(assertNotNull(recording.durationMs) >= 1_200)
    }

    /** Someone who has already put the phone away would never know. */
    @Test
    fun goesOnAfterDyingInTheFirstSecond() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        library.setActive(id)
        OggOpusWriter(library.audioFile(id)).abandon() // the start of a file, without any sound yet
        val restarted = Library(root)
        assertEquals(id, restarted.interrupted)
        assertEquals(id, restarted.worthContinuing())
        val recorder = Recorder(restarted, scope) {}
        recorder.resume(id) { SilentSource() }
        runBlocking { withTimeout(30_000) { recorder.live.first { (it?.elapsedMs ?: 0) >= 1_000 } } }
        recorder.stop()
        assertTrue(restarted.get(id)!!.durationMs!! >= 1_000)
    }
}
