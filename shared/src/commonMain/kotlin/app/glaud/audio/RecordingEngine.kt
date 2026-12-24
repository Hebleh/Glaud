package app.glaud.audio

import app.glaud.attempt
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A live source of 16 kHz mono audio. */
interface PcmSource : Closeable {
    /** Blocks until some samples are ready. Returns how many were read, or -1 when the source has ended. */
    fun read(buffer: ShortArray): Int
}

enum class Signal { Good, Quiet, Silent }

/** Something is wrong, but the recording is still running and Glaud keeps trying to fix it. */
enum class Problem(val message: String) {
    Microphone("The microphone stopped. Glaud keeps trying to get it back."),
    Storage("Storage is full. Free up space now. Until then the audio is only in memory."),
}

data class LiveRecording(
    val id: String,
    val elapsedMs: Long = 0,
    val paused: Boolean = false,
    /** Current loudness from 0 to 1, for the level meter. */
    val level: Float = 0f,
    val signal: Signal = Signal.Good,
    val markCount: Int = 0,
    val problem: Problem? = null,
)

/**
 * Records to a file until it is told to stop, whatever happens in between.
 *
 * - If the microphone fails, hangs or is taken away, it is reopened for as long as it takes.
 * - The microphone and the file have a thread each, so a slow disk never costs any sound.
 * - If the disk is full, audio waits in memory while [freeSpace] makes room.
 * - Every few seconds the file is forced onto the storage, so a dead battery costs seconds and not the lecture.
 */
class RecordingEngine(
    id: String,
    private val file: File,
    source: PcmSource,
    private val reopen: () -> PcmSource,
    private val freeSpace: () -> Unit = {},
    private val append: Boolean = false,
    private val openWriter: (File) -> OggOpusWriter = { if (append) OggOpusWriter.append(it) else OggOpusWriter(it) },
    private val timing: Timing = Timing(),
    private val onGap: (atMs: Long, lostMs: Long) -> Unit = { _, _ -> },
    private val onFinished: (durationMs: Long, error: Throwable?) -> Unit,
) {
    /** Shortened in tests. */
    class Timing(val syncMs: Long = 5_000, val stalledMs: Long = 4_000, val retryMs: Long = 1_000, val giveUpMs: Long = 10_000)

    private val _state = MutableStateFlow(LiveRecording(id))
    val state: StateFlow<LiveRecording> = _state.asStateFlow()

    /** [lostMs] is how long nothing was heard before this block. */
    private class Block(val samples: ShortArray, val lostMs: Long)

    private val queue = LinkedBlockingQueue<Block>(MAX_QUEUED_BLOCKS)
    @Volatile private var lastHeard = System.currentTimeMillis() // the wall clock, because others stop while a computer sleeps
    @Volatile private var capture = Capture { source }
    @Volatile private var stopping = false
    @Volatile private var storageFull = false
    private val thread = Thread(::run, "glaud-recorder").apply { priority = Thread.MAX_PRIORITY }

    fun start() {
        capture.start()
        thread.start()
    }

    fun setPaused(paused: Boolean) = _state.update { it.copy(paused = paused, level = 0f) }

    /** Counts a mark and returns its position in the recording. */
    fun mark(): Long {
        _state.update { it.copy(markCount = it.markCount + 1) }
        return _state.value.elapsedMs
    }

    /** Stops and waits until the file is complete. */
    fun stop() {
        stopping = true
        capture.retire()
        thread.join(timing.giveUpMs + 5_000)
    }

    /** Opens and reads one source on its own thread, because a broken audio driver can block forever. */
    private inner class Capture(private val open: () -> PcmSource) {
        @Volatile private var lastAudio = System.nanoTime()
        @Volatile private var failed = false
        @Volatile private var retired = false
        /** Set once nothing more will arrive from here. */
        @Volatile var done = false
            private set
        @Volatile var ended = false
            private set
        @Volatile private var source: PcmSource? = null

        fun start() = Thread(::run, "glaud-microphone").apply { priority = Thread.MAX_PRIORITY; isDaemon = true }.start()

        private fun run() {
            try {
                val source = open().also { source = it }
                val buffer = ShortArray(SAMPLE_RATE / 10)
                while (!retired) {
                    val count = source.read(buffer)
                    if (count < 0) {
                        ended = !retired
                        return
                    }
                    if (count == 0) continue
                    lastAudio = System.nanoTime()
                    val now = System.currentTimeMillis()
                    val lost = now - lastHeard
                    lastHeard = now
                    // Keep draining the source while paused so stale audio is not recorded on resume.
                    if (!_state.value.paused) queue.offer(Block(buffer.copyOf(count), lost))
                }
            } catch (_: Throwable) {
                failed = true
            } finally {
                attempt { source?.close() }
                done = true
            }
        }

        fun stalled() = failed || System.nanoTime() - lastAudio > timing.stalledMs.milliseconds

        /** Lets the current read finish, and only closes the source from outside if it is stuck. */
        fun retire() {
            if (retired) return
            retired = true
            Thread {
                Thread.sleep(2_000)
                if (!done) attempt { source?.close() }
            }.apply { isDaemon = true }.start()
        }
    }

    private fun run() {
        var writer: OggOpusWriter? = null
        var error: Throwable? = null
        try {
            writer = createWriter()
            if (writer != null) {
                val saving = keepSaving(writer)
                try {
                    record(writer)
                } finally {
                    saving.interrupt()
                }
            }
        } catch (e: Throwable) {
            error = e
        } finally {
            capture.retire()
            try {
                writer?.let(::finish)
            } catch (e: Throwable) {
                error = error ?: e
            }
            val durationMs = writer?.let { it.samplesWritten * 1000 / SAMPLE_RATE } ?: 0
            onFinished(durationMs, error)
        }
    }

    private fun createWriter(): OggOpusWriter? {
        while (true) {
            try {
                return openWriter(file)
            } catch (e: IOException) {
                if (stopping) throw e
                reportStorage(true)
                attempt(freeSpace)
                Thread.sleep(timing.retryMs)
            }
        }
    }

    private fun record(writer: OggOpusWriter) {
        val meter = SignalMeter()
        var nextOpen = 0L
        var nextCleanup = 0L
        var stopBy = Long.MAX_VALUE
        _state.update { it.copy(elapsedMs = writer.samplesWritten * 1000 / SAMPLE_RATE) }
        while (true) {
            val complete = capture.done // checked first, so that nothing can slip in between this and an empty queue
            val block = queue.poll(100, TimeUnit.MILLISECONDS)
            if (block != null) {
                if (block.lostMs > GAP_MS) attempt { onGap(writer.samplesWritten * 1000 / SAMPLE_RATE, block.lostMs) }
                try {
                    writer.write(block.samples)
                    if (storageFull) reportStorage(false)
                } catch (_: Exception) { // the writer keeps the audio and saves it once there is room
                    reportStorage(true)
                    if (System.nanoTime() >= nextCleanup) {
                        nextCleanup = System.nanoTime() + timing.retryMs.milliseconds
                        attempt(freeSpace)
                    }
                }
                val (level, signal) = runCatching { meter.measure(block.samples, block.samples.size) }.getOrDefault(0f to Signal.Good)
                _state.update {
                    it.copy(
                        elapsedMs = writer.samplesWritten * 1000 / SAMPLE_RATE, level = level, signal = signal,
                        problem = it.problem.takeIf { p -> p != Problem.Microphone },
                    )
                }
                continue
            }
            if (stopping) {
                // The last tenth of a second is still on its way, unless the microphone is stuck.
                if (stopBy == Long.MAX_VALUE) stopBy = System.nanoTime() + 1_000L.milliseconds
                if (complete || System.nanoTime() > stopBy) return
                continue
            }
            if (capture.ended && complete) return
            if (capture.stalled() && System.nanoTime() >= nextOpen) {
                _state.update { it.copy(problem = Problem.Microphone, level = 0f) }
                nextOpen = System.nanoTime() + timing.retryMs.milliseconds
                capture.retire()
                capture = Capture(reopen).also { it.start() }
            }
        }
    }

    private fun reportStorage(full: Boolean) {
        storageFull = full
        _state.update { it.copy(problem = if (full) Problem.Storage else it.problem.takeIf { p -> p != Problem.Storage }) }
    }

    /** On its own thread because this can take a while on a busy phone. */
    private fun keepSaving(writer: OggOpusWriter) = Thread({
        try {
            while (true) {
                Thread.sleep(timing.syncMs)
                attempt(writer::sync)
            }
        } catch (_: InterruptedException) {
        }
    }, "glaud-save").apply { isDaemon = true; start() }

    private fun finish(writer: OggOpusWriter) {
        val deadline = System.nanoTime() + timing.giveUpMs.milliseconds
        while (true) {
            try {
                return writer.close()
            } catch (e: IOException) {
                if (System.nanoTime() > deadline) {
                    writer.abandon()
                    throw e
                }
                attempt(freeSpace)
                Thread.sleep(200)
            }
        }
    }

    private companion object {
        /** Ten minutes, for when the disk is busy. A full disk does not fill this, because the writer keeps that audio compressed. */
        const val MAX_QUEUED_BLOCKS = 10 * 60 * 10
        const val GAP_MS = 3_000
    }
}

/** In nanoseconds, to compare with [System.nanoTime]. */
private val Long.milliseconds get() = TimeUnit.MILLISECONDS.toNanos(this)

/** Turns raw audio into a meter value and a warning when the speaker is too far away or the mic is blocked. */
internal class SignalMeter {
    private val leveler = SpeechLeveler()
    private var silentSamples = 0L

    fun measure(buffer: ShortArray, count: Int): Pair<Float, Signal> {
        val floats = buffer.toFloats(count)
        leveler.observe(floats)
        val peak = floats.fold(0f) { m, x -> max(m, kotlin.math.abs(x)) }
        silentSamples = if (peak < 2f / 32768f) silentSamples + count else 0
        val speech = leveler.speechLevelDb
        val signal = when {
            silentSamples > SAMPLE_RATE * 3 -> Signal.Silent
            speech != null && speech < QUIET_DB -> Signal.Quiet
            else -> Signal.Good
        }
        return ((toDb(peak) + 60f) / 60f).coerceIn(0f, 1f) to signal
    }

    private companion object {
        const val QUIET_DB = -52f
    }
}
