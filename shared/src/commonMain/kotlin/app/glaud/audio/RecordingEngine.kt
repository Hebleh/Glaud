package app.glaud.audio

import java.io.Closeable
import java.io.File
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

data class LiveRecording(
    val id: String,
    val elapsedMs: Long = 0,
    val paused: Boolean = false,
    /** Current loudness from 0 to 1, for the level meter. */
    val level: Float = 0f,
    val signal: Signal = Signal.Good,
    val markCount: Int = 0,
)

/** Records one [PcmSource] to a file on its own thread. */
class RecordingEngine(
    id: String,
    private val file: File,
    private val source: PcmSource,
    private val onFinished: (durationMs: Long, error: Throwable?) -> Unit,
) {
    private val _state = MutableStateFlow(LiveRecording(id))
    val state: StateFlow<LiveRecording> = _state.asStateFlow()

    @Volatile private var stopping = false
    private val thread = Thread(::run, "glaud-recorder").apply { priority = Thread.MAX_PRIORITY }

    fun start() = thread.start()

    fun setPaused(paused: Boolean) = _state.update { it.copy(paused = paused, level = 0f) }

    /** Counts a mark and returns its position in the recording. */
    fun mark(): Long {
        _state.update { it.copy(markCount = it.markCount + 1) }
        return _state.value.elapsedMs
    }

    /** Stops and waits until the file is complete. */
    fun stop() {
        stopping = true
        thread.join(5_000)
    }

    private fun run() {
        var error: Throwable? = null
        var durationMs = 0L
        try {
            OggOpusWriter(file).use { writer ->
                val buffer = ShortArray(SAMPLE_RATE / 10)
                val meter = SignalMeter()
                while (!stopping) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    // Keep draining the source while paused so stale audio is not recorded on resume.
                    if (count == 0 || _state.value.paused) continue
                    writer.write(buffer, count)
                    durationMs = writer.samplesWritten * 1000 / SAMPLE_RATE
                    val (level, signal) = meter.measure(buffer, count)
                    _state.update { it.copy(elapsedMs = durationMs, level = level, signal = signal) }
                }
            }
        } catch (e: Throwable) {
            error = e
        } finally {
            source.close()
            onFinished(durationMs, error)
        }
    }
}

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
