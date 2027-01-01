package app.glaud.recording

import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.PcmSource
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.Signal
import app.glaud.data.Gap
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.store.Library
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Everything here breaks something on purpose and checks that the lecture is still there. */
class RecordingEngineTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val file = File(root, "audio.opus")
    private val quick = RecordingEngine.Timing(syncMs = 20, stalledMs = 150, retryMs = 20, giveUpMs = 500)

    @AfterTest
    fun cleanUp() {
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    /** A steady tone, served as fast as it is read. Fails, hangs or ends after [blocks] blocks of 100 ms. */
    private class Tone(private val blocks: Int, private val then: Then = Then.End) : PcmSource {
        enum class Then { End, Fail, Hang, Wait }
        private var served = 0
        val closed = CountDownLatch(1)

        override fun read(buffer: ShortArray): Int {
            if (served >= blocks) {
                when (then) {
                    Then.End -> return -1
                    Then.Fail -> throw IOException("microphone unplugged")
                    Then.Hang -> CountDownLatch(1).await()
                    Then.Wait -> Thread.sleep(5).also { return 0 }
                }
            }
            for (i in buffer.indices) buffer[i] = (8_000 * sin(i * 0.2)).toInt().toShort()
            served++
            return buffer.size
        }

        override fun close() = closed.countDown()
    }

    /** A disk that is full while [full] is set, and tears the write it fails on. */
    private class FullDisk(file: File) : RandomAccessFile(file, "rw") {
        @Volatile var full = false
        val refused = AtomicInteger()
        override fun write(bytes: ByteArray) {
            if (full) {
                super.write(bytes, 0, bytes.size / 3)
                refused.incrementAndGet()
                throw IOException("No space left on device")
            }
            super.write(bytes)
        }
    }

    private class Outcome {
        val done = CountDownLatch(1)
        var durationMs = 0L
        var error: Throwable? = null
        fun await() = assertTrue(done.await(20, TimeUnit.SECONDS), "the recording never finished")
    }

    private fun engine(
        outcome: Outcome, vararg sources: PcmSource, freeSpace: () -> Unit = {}, append: Boolean = false, writer: ((File) -> OggOpusWriter)? = null,
        onGap: (Gap) -> Unit = {},
    ): RecordingEngine {
        val rest = ArrayDeque(sources.drop(1))
        return RecordingEngine(
            "test", file, sources[0], { rest.removeFirstOrNull() ?: throw IOException("still unplugged") }, freeSpace, append,
            writer ?: { if (append) OggOpusWriter.append(it) else OggOpusWriter(it) }, quick, onGap,
        ) { ms, error -> outcome.durationMs = ms; outcome.error = error; outcome.done.countDown() }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!condition()) {
            assertTrue(System.nanoTime() < deadline, "timed out waiting for $what")
            Thread.sleep(5)
        }
    }

    /** Loudness of each tenth of a second. */
    private fun levels(startMs: Long = 0): List<Int> = OggOpusReader(file, startMs).use { reader ->
        generateSequence { reader.read() }.flatMap { it.asSequence() }.chunked(SAMPLE_RATE / 10) { block -> block.maxOf { abs(it.toInt()) } }.toList()
    }

    @Test
    fun carriesOnWhenTheMicrophoneFails() {
        val outcome = Outcome()
        val broken = Tone(12, Tone.Then.Fail)
        engine(outcome, broken, Tone(8, Tone.Then.Fail), Tone(10)).start()
        outcome.await()
        assertNull(outcome.error)
        assertEquals(3_000, outcome.durationMs)
        assertEquals(3_000, OggOpusReader.durationMs(file))
        assertTrue(broken.closed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun carriesOnWhenTheMicrophoneHangs() {
        val outcome = Outcome()
        val engine = engine(outcome, Tone(12, Tone.Then.Hang), Tone(8))
        engine.start()
        waitUntil("the warning") { engine.state.value.problem == Problem.Microphone || outcome.done.count == 0L }
        outcome.await()
        assertEquals(2_000, outcome.durationMs)
    }

    @Test
    fun canBeStoppedWhileTheMicrophoneIsGone() {
        val outcome = Outcome()
        val engine = engine(outcome, Tone(12, Tone.Then.Fail)) // and it never comes back
        engine.start()
        waitUntil("the warning") { engine.state.value.problem == Problem.Microphone }
        engine.stop()
        outcome.await()
        assertEquals(1_200, OggOpusReader.durationMs(file))
    }

    @Test
    fun losesNothingWhenTheDiskFillsUpForAWhile() {
        val outcome = Outcome()
        val disk = FullDisk(file)
        val source = Tone(300, Tone.Then.Wait)
        var asked = 0
        val engine = engine(outcome, source, freeSpace = { asked++ }, writer = { OggOpusWriter.over(disk) })
        disk.full = true
        engine.start()
        waitUntil("all the audio") { engine.state.value.elapsedMs == 30_000L }
        assertEquals(Problem.Storage, engine.state.value.problem)
        assertTrue(disk.refused.get() > 0 && asked > 0)
        disk.full = false
        engine.stop()
        outcome.await()
        assertNull(outcome.error)
        assertEquals(30_000, OggOpusReader.durationMs(file))
        assertTrue(levels().all { it > 4_000 }, "there is a hole in the audio")
    }

    @Test
    fun keepsWhatFitsWhenTheDiskStaysFull() {
        val outcome = Outcome()
        val disk = FullDisk(file)
        val engine = engine(outcome, Tone(100, Tone.Then.Wait), writer = { OggOpusWriter.over(disk) })
        engine.start()
        waitUntil("some audio") { engine.state.value.elapsedMs == 10_000L }
        disk.full = true
        engine.stop()
        outcome.await()
        assertNotNull(outcome.error)
        assertTrue(OggOpusReader.durationMs(file) in 9_000..10_000)
        assertEquals(OggOpusReader.durationMs(file), outcome.durationMs, "another recording can fill in the rest")
    }

    @Test
    fun carriesOnAfterAnErrorNobodyExpected() {
        val outcome = Outcome()
        var writes = 0
        val shaky = object : RandomAccessFile(file, "rw") {
            override fun write(bytes: ByteArray) {
                if (++writes == 6) throw OutOfMemoryError("on purpose")
                super.write(bytes)
            }
        }
        engine(outcome, Tone(100), writer = { OggOpusWriter.over(shaky) }).start()
        outcome.await()
        assertNull(outcome.error)
        assertTrue(OggOpusReader.durationMs(file) >= 9_900, "only ${OggOpusReader.durationMs(file)} ms of 10 seconds")
    }

    @Test
    fun waitsForAFileThatCannotBeCreatedYet() {
        val outcome = Outcome()
        var attempts = 0
        val engine = engine(outcome, Tone(50, Tone.Then.Wait), writer = { if (attempts++ < 3) throw IOException("busy") else OggOpusWriter(it) })
        engine.start()
        waitUntil("the audio from before the file existed") { engine.state.value.elapsedMs == 5_000L }
        engine.stop()
        outcome.await()
        assertEquals(5_000, OggOpusReader.durationMs(file))
    }

    @Test
    fun keepsTheVeryLastSound() = repeat(20) {
        val outcome = Outcome()
        val engine = engine(outcome, Tone(7, Tone.Then.Wait))
        engine.start()
        Thread.sleep(it.toLong())
        engine.stop()
        outcome.await()
        // However early it is stopped, everything that was read is in the file.
        assertEquals(outcome.durationMs, if (outcome.durationMs == 0L) 0 else OggOpusReader.durationMs(file))
    }

    /** Each change wakes up the app, which adds up during a class. */
    @Test
    fun saysLittleWhileNobodyIsLooking() {
        for (looking in listOf(false, true)) {
            val changes = AtomicInteger()
            val engine = RecordingEngine("test", file, Tone(105, Tone.Then.Wait), { throw IOException() }, timing = quick, watched = { looking }) { _, _ -> }
            scope.launch(Dispatchers.Unconfined) { engine.state.collect { changes.incrementAndGet() } }
            engine.start()
            waitUntil("the sound") { engine.state.value.elapsedMs >= 10_000 && file.length() > 0 }
            Thread.sleep(50)
            if (looking) assertTrue(changes.get() > 100) else assertTrue(changes.get() <= 12, "$changes changes in ten seconds")
            assertEquals(10_500, engine.mark(), "a mark is exact all the same")
            engine.stop()
        }
    }

    @Test
    fun notesHowMuchIsMissing() {
        val outcome = Outcome()
        val gaps = ArrayList<Gap>()
        val asleep = object : PcmSource { // like a laptop whose lid was closed for a moment
            val before = Tone(10, Tone.Then.Wait)
            var served = 0
            override fun read(buffer: ShortArray): Int {
                if (served++ == 10) Thread.sleep(3_200)
                return if (served > 20) -1 else Tone(1).read(buffer)
            }
            override fun close() = before.close()
        }
        val slow = RecordingEngine.Timing(stalledMs = 60_000)
        RecordingEngine("test", file, asleep, { throw IOException() }, timing = slow, onGap = { gaps += it }) { ms, _ ->
            outcome.durationMs = ms
            outcome.done.countDown()
        }.start()
        outcome.await()
        assertEquals(2_000, outcome.durationMs)
        assertEquals(1_000, gaps.single().atMs)
        assertTrue(gaps.single().lostMs in 3_000..6_000)
        assertFalse(gaps.single().silent)
    }

    @Test
    fun notesWhenSomethingElseHadTheMicrophone() {
        for (callEnds in listOf(true, false)) {
            val outcome = Outcome()
            val gaps = ArrayList<Gap>()
            var served = 0
            // Two seconds of a lecture, a moment without the microphone that is not worth a note, and then a phone call.
            val source = object : PcmSource {
                override val muted get() = served in 6..10 || served in 21..60 || (!callEnds && served > 60)
                override fun read(buffer: ShortArray): Int {
                    if (++served > 80) return -1
                    buffer.fill(if (muted) 0 else 5_000)
                    return buffer.size
                }
                override fun close() = Unit
            }
            val engine = RecordingEngine("test", file, source, { throw IOException() }, timing = quick, onGap = { gaps += it }) { ms, _ ->
                outcome.durationMs = ms
                outcome.done.countDown()
            }
            engine.start()
            outcome.await()
            assertEquals(8_000, outcome.durationMs)
            assertEquals(listOf(Gap(2_000, if (callEnds) 4_000 else 6_000, silent = true)), gaps.toList())
            assertEquals(if (callEnds) Signal.Good else Signal.Silent, engine.state.value.signal)
        }
    }

    /** Pictures find their place through this. */
    @Test
    fun notesTheTimeAtTheStartAndAfterEveryPause() {
        var clock = 1_000_000_000_000
        var served = 0
        val times = ArrayList<Pair<Long, Long>>()
        val outcome = Outcome()
        lateinit var engine: RecordingEngine
        // Half a minute of a lecture, five minutes of pause, and another half minute. Then someone sets the clock back.
        val source = object : PcmSource {
            override fun read(buffer: ShortArray): Int {
                when (served++) {
                    300 -> {
                        waitUntil("the first part") { engine.state.value.elapsedMs == 30_000L }
                        engine.setPaused(true)
                    }
                    3_300 -> engine.setPaused(false)
                    3_600 -> clock -= 3_600_000
                    3_650 -> return -1
                }
                clock += 100
                buffer.fill(5_000)
                return buffer.size
            }
            override fun close() = Unit
        }
        fun late() = if (served % 40 == 0) 1_500 else 0 // some sound takes longer to arrive, which is not worth a note
        val timing = RecordingEngine.Timing(stalledMs = 60_000, wallClock = { clock + late() })
        engine = RecordingEngine("test", file, source, { throw IOException() }, timing = timing, onClock = { at, time -> times += at to time }) { ms, _ ->
            outcome.durationMs = ms
            outcome.done.countDown()
        }
        engine.start()
        outcome.await()
        assertEquals(65_000, outcome.durationMs)
        assertEquals(listOf(0L, 30_000L, 60_000L), times.map { it.first })
        assertEquals(330_000, times[1].second - times[0].second)
        assertEquals(30_000 - 3_600_000, times[2].second - times[1].second)
    }

    @Test
    fun continuesAfterACrashAndAfterAStop() {
        val writer = OggOpusWriter(file)
        writer.write(ShortArray(SAMPLE_RATE * 5) { 6_000 })
        val atCrash = file.readBytes()
        writer.close()
        file.writeBytes(atCrash.copyOf(atCrash.size - 50)) // the last page was only half written
        val kept = OggOpusReader.durationMs(file)
        assertTrue(kept in 3_900..5_000)
        repeat(2) { // the first time after a crash, the second after a normal stop
            val outcome = Outcome()
            engine(outcome, Tone(20), append = true).start()
            outcome.await()
            assertTrue(outcome.durationMs - kept - 2_000 * (it + 1) in 0..100 * (it + 1), "got ${outcome.durationMs} after $kept")
            assertEquals(outcome.durationMs, OggOpusReader.durationMs(file))
            assertTrue(abs(levels().size - outcome.durationMs / 100) <= 1)
        }
    }

    // The recorder around it

    private val scope = CoroutineScope(Dispatchers.Default)

    @Test
    fun aFailedStartDoesNotBlockTheNextOne() {
        val library = Library(root)
        val saved = ArrayList<Recording>()
        val recorder = Recorder(library, scope) { saved += it }
        val folder = File(root, "recordings")
        folder.delete()
        folder.writeText("in the way") // stands in for storage that refuses everything
        assertFailsWith<IOException> { recorder.start(RecordingKind.Class) { Tone(20) } }
        assertEquals(false, recorder.isRecording.value)
        folder.delete()
        recorder.start(RecordingKind.Class) { Tone(20) }
        waitUntil("the recording") { saved.isNotEmpty() }
        assertEquals(2_000, library.items.value.single().recording.durationMs)
        scope.cancel()
    }

    @Test
    fun continuingNeverCostsWhatWasSavedBefore() {
        val library = Library(root)
        val recorder = Recorder(library, scope) {}
        recorder.start(RecordingKind.Class) { Tone(50) }
        waitUntil("the first part") { library.items.value.singleOrNull()?.recording?.durationMs == 5_000L && !recorder.isRecording.value }
        val id = library.items.value.single().recording.id
        val audio = library.audioFile(id)
        audio.setWritable(false) // stands in for storage that refuses to go on

        recorder.resume(id) { Tone(20, Tone.Then.Wait) }
        waitUntil("the warning") { recorder.live.value?.problem == Problem.Storage }
        recorder.stop()
        waitUntil("the end") { !recorder.isRecording.value }
        audio.setWritable(true)
        assertEquals(5_000, library.get(id)?.durationMs)
        assertEquals(5_000, OggOpusReader.durationMs(audio))
        assertEquals(null, Library(root).interrupted, "a recording that was stopped must not come back by itself")
        scope.cancel()
    }

    @Test
    fun aLostInfoFileDoesNotLoseTheRecording() {
        val library = Library(root)
        val recorder = Recorder(library, scope) {}
        recorder.start(RecordingKind.Class) { Tone(20, Tone.Then.Wait) }
        val id = recorder.live.value!!.id
        assertEquals(id, File(root, "active").readText())
        waitUntil("some audio") { (recorder.live.value?.elapsedMs ?: 0) >= 1_000 }
        File(root, "recordings/$id/recording.json").delete()
        recorder.mark()
        recorder.stop()
        waitUntil("the end") { !recorder.isRecording.value }
        assertEquals(2_000, Library(root).get(id)?.durationMs)
        scope.cancel()
    }
}
