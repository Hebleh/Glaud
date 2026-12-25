package app.glaud.audio

import app.glaud.data.attempt
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A live source of 16 kHz mono audio. */
interface PcmSource : Closeable {
    /** Blocks until some samples are ready. Returns how many were read, or -1 when the source has ended. */
    fun read(buffer: ShortArray): Int

    /** True while the system has given the microphone to something else, such as a phone call, and only silence arrives here. */
    val muted: Boolean get() = false

    /** Whether this computer's own sound has arrived as well, or null where only the microphone is recorded. */
    val computerHeard: Boolean? get() = null

    /** What people call the microphone, where the system says so. */
    val microphoneName: String? get() = null
}

/** Milliseconds for measuring how long something took. Keeps counting while the device sleeps. */
internal expect fun steadyClockMs(): Long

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
    /** See [PcmSource.computerHeard]. */
    val computerHeard: Boolean? = null,
    /** See [PcmSource.microphoneName]. */
    val microphoneName: String? = null,
)

/**
 * Records to a file until it is told to stop, whatever happens in between.
 *
 * - If the microphone fails, hangs or is taken away, it is reopened for as long as it takes.
 * - The microphone and the file have a thread each, so a slow disk never costs any sound.
 * - If the disk is full, audio waits in memory while [freeSpace] makes room.
 * - Every few seconds the file is forced onto the storage, so a dead battery costs seconds and not the lecture.
 * - An error nobody thought of costs a tenth of a second at most. Only [stop] ends a recording.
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
    private val onClock: (atMs: Long, timeMs: Long) -> Unit = { _, _ -> },
    /** Whether someone is looking, so that the level has to move with the voice. */
    private val watched: () -> Boolean = { true },
    private val onFinished: (durationMs: Long, error: Throwable?) -> Unit,
) {
    /** Shortened in tests. */
    class Timing(
        val syncMs: Long = 5_000, val stalledMs: Long = 4_000, val retryMs: Long = 1_000, val giveUpMs: Long = 10_000,
        val wallClock: () -> Long = System::currentTimeMillis,
    )

    private val _state = MutableStateFlow(LiveRecording(id))
    val state: StateFlow<LiveRecording> = _state.asStateFlow()

    /** [lostMs] is how long nothing was heard before this block, and [timeMs] what the clock on the wall said when it began. */
    private class Block(val samples: ShortArray, val timeMs: Long, val lostMs: Long, val muted: Boolean, val computerHeard: Boolean?, val microphoneName: String?)

    private val queue = LinkedBlockingQueue<Block>(MAX_QUEUED_BLOCKS)
    @Volatile private var lastHeard = steadyClockMs()
    private var mutedFromMs: Long? = null
    /** The place in the recording whose time was noted last, and that time. */
    private var clockAtMs = 0L
    private var clockTimeMs = 0L
    private var nextCleanup = 0L
    @Volatile private var capture = Capture { source }
    @Volatile private var stopping = false
    @Volatile private var storageFull = false
    @Volatile private var savedMs = 0L
    private val thread = Thread(::run, "glaud-recorder").apply { priority = Thread.MAX_PRIORITY }

    fun start() {
        capture.start()
        thread.start()
    }

    fun setPaused(paused: Boolean) = _state.update { it.copy(paused = paused, level = 0f) }

    /** Counts a mark and returns its position in the recording. */
    fun mark(): Long {
        _state.update { it.copy(markCount = it.markCount + 1) }
        return savedMs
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
                    val now = steadyClockMs()
                    val time = timing.wallClock() - count * 1000L / SAMPLE_RATE
                    // Keep draining the source while paused so stale audio is not recorded on resume.
                    val taken = _state.value.paused || queue.offer(Block(buffer.copyOf(count), time, now - lastHeard, source.muted, source.computerHeard, source.microphoneName))
                    if (taken) lastHeard = now // or else the next block notes what did not fit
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
                    noteMuted(false, writer.lengthMs)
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
            onFinished(writer?.lengthMs ?: 0, error)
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
        var stopBy = Long.MAX_VALUE
        savedMs = writer.lengthMs
        _state.update { it.copy(elapsedMs = savedMs) }
        while (true) {
            val complete = capture.done // checked first, so that nothing can slip in between this and an empty queue
            val block = queue.poll(100, TimeUnit.MILLISECONDS)
            if (block != null) {
                survive { save(block, writer, meter) }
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
                nextOpen = System.nanoTime() + timing.retryMs.milliseconds
                survive {
                    _state.update { it.copy(problem = Problem.Microphone, level = 0f) }
                    capture.retire()
                    capture = Capture(reopen).also { it.start() }
                }
            }
        }
    }

    private fun save(block: Block, writer: OggOpusWriter, meter: SignalMeter) {
        val at = writer.lengthMs
        try {
            writer.write(block.samples)
            if (storageFull) reportStorage(false)
        } catch (_: IOException) { // the writer keeps the audio and saves it once there is room
            reportStorage(true)
            if (System.nanoTime() >= nextCleanup) {
                nextCleanup = System.nanoTime() + timing.retryMs.milliseconds
                attempt(freeSpace)
            }
        }
        if (block.lostMs > GAP_MS) attempt { onGap(at, block.lostMs) }
        noteClock(at, block.timeMs)
        noteMuted(block.muted, at)
        savedMs = writer.lengthMs
        val (level, signal) = meter.measure(block.samples)
        fun LiveRecording.now() = copy(
            elapsedMs = savedMs, level = level, signal = if (block.muted) Signal.Silent else signal,
            problem = problem.takeIf { it != Problem.Microphone }, computerHeard = block.computerHeard, microphoneName = block.microphoneName,
        )
        // Each change wakes up everything that shows it. In the background once a second is enough, except for news.
        val shown = _state.value
        if (watched() || savedMs - shown.elapsedMs >= 1_000 || shown.now() != shown.copy(elapsedMs = savedMs, level = level)) _state.update { it.now() }
    }

    /** Even running out of memory must not end a recording. */
    private fun survive(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
        }
    }

    /** The silence during a phone call is saved like any other sound, so the transcript has to say that something is missing there. */
    private fun noteMuted(muted: Boolean, atMs: Long) {
        val from = mutedFromMs ?: atMs
        mutedFromMs = if (muted) from else null
        if (!muted && atMs - from > GAP_MS) attempt { onGap(from, atMs - from) }
    }

    /**
     * Notes what the clock on the wall says at the start, and again whenever a pause or a gap has set the recording back.
     * This is how pictures find their place later. Not more often than needed, because each note is saved at once.
     */
    private fun noteClock(atMs: Long, timeMs: Long) {
        val expected = clockTimeMs + atMs - clockAtMs
        if (abs(timeMs - expected) < CLOCK_OFF_MS || timeMs - clockTimeMs in 0..<CLOCK_EVERY_MS) return
        clockAtMs = atMs
        clockTimeMs = timeMs
        attempt { onClock(atMs, timeMs) }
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
        const val CLOCK_OFF_MS = 2_000
        const val CLOCK_EVERY_MS = 10_000
    }
}

private val OggOpusWriter.lengthMs get() = samplesWritten * 1000 / SAMPLE_RATE

/** In nanoseconds, to compare with [System.nanoTime]. */
private val Long.milliseconds get() = TimeUnit.MILLISECONDS.toNanos(this)

/** Turns raw audio into a meter value and a warning when the speaker is too far away or the mic is blocked. */
internal class SignalMeter {
    private val leveler = SpeechLeveler()
    private var silentSamples = 0L

    fun measure(samples: ShortArray): Pair<Float, Signal> {
        var sum = 0f
        var peak = 0f
        for (sample in samples) {
            val x = sample / 32768f
            sum += x * x
            peak = max(peak, abs(x))
        }
        if (samples.isNotEmpty()) leveler.observe(sqrt(sum / samples.size))
        silentSamples = if (peak < 2f / 32768f) silentSamples + samples.size else 0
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
