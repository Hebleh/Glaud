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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
        recorder.mark()
        recorder.stop()
        withTimeout(30_000) { recorder.isRecording.first { !it } }
        val recording = library.items.value.single().recording
        assertEquals(listOf(recording.id), saved)
        assertTrue(recording.marks.single().atMs >= 1_200)
        assertTrue(assertNotNull(recording.durationMs) >= 1_200)
    }

    /** Someone was in a hurry and started a new one instead of continuing. */
    @Test
    fun aRecordingThatDiedIsFinishedWhenTheNextOneStarts(): Unit = runBlocking {
        val library = Library(root)
        val died = library.create(RecordingKind.Class).id
        library.setActive(died)
        OggOpusWriter(library.audioFile(died)).use { it.write(ShortArray(16_000 * 3)) }
        val restarted = Library(root)
        val saved = MutableStateFlow(emptyList<String>())
        val recorder = Recorder(restarted, scope) { recording -> saved.update { it + recording.id } }
        recorder.start(RecordingKind.Class) { SilentSource() }
        val next = recorder.live.value!!.id
        assertEquals(listOf(died), withTimeout(30_000) { saved.first { it.isNotEmpty() } }, "while the next one is running")
        assertEquals(next, Library(root).interrupted, "that is the one to continue now")
        withTimeout(30_000) { recorder.live.first { (it?.elapsedMs ?: 0) >= 1_200 } }
        recorder.stop()
        assertEquals(listOf(died, next), withTimeout(30_000) { saved.first { it.size == 2 } })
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

    /** The notification of a phone counts on from the first time it gets. With 0:00, it would look as if everything before was lost. */
    @Test
    fun aContinuedRecordingBeginsWithTheTimeItAlreadyHas() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        library.setActive(id)
        OggOpusWriter(library.audioFile(id)).use { it.write(ShortArray(16_000 * 3)) }
        val recorder = Recorder(Library(root), scope) {}
        var begins: Pair<Long, Long>? = null
        scope.launch(Dispatchers.Unconfined) { begins = recorder.live.first { it != null }!!.elapsedMs to recorder.positionMs }
        recorder.resume(id) { SilentSource() }
        recorder.stop()
        assertEquals(3_000L to 3_000L, begins)
    }
}
