package app.glaud.audio

import app.glaud.audio.SpeechLeveler
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.OggOpusReader
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A speaker that accepts 16 kHz mono audio. */
interface PcmSink : Closeable {
    /** Blocks until the samples are queued. */
    fun write(samples: ShortArray)
}

data class Playback(val recordingId: String, val positionMs: Long)

/** Plays recordings with the same quiet-voice boost the transcriber uses. */
class Player(private val openSink: () -> PcmSink) {
    private val _state = MutableStateFlow<Playback?>(null)

    /** Null when nothing is playing. */
    val state: StateFlow<Playback?> = _state.asStateFlow()

    private class Session {
        @Volatile var stopped = false
    }

    private var session: Session? = null

    @Synchronized
    fun play(recordingId: String, file: File, fromMs: Long = 0) {
        stop()
        val mine = Session()
        session = mine
        _state.value = Playback(recordingId, fromMs)
        Thread({ run(mine, recordingId, file, fromMs) }, "glaud-player").apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stop() {
        session?.stopped = true
        session = null
        _state.value = null
    }

    private fun run(mine: Session, recordingId: String, file: File, fromMs: Long) {
        try {
            val leveler = SpeechLeveler()
            var samples = 0L
            openSink().use { sink ->
                OggOpusReader(file, fromMs).use { reader ->
                    while (!mine.stopped) {
                        val block = reader.read() ?: break
                        sink.write(leveler.process(block.toFloats()).toShorts())
                        samples += block.size
                        synchronized(this) {
                            if (!mine.stopped) _state.value = Playback(recordingId, fromMs + samples * 1000 / SAMPLE_RATE)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // No audio device, or the recording was deleted: playback just ends.
        } finally {
            synchronized(this) { if (session === mine) stop() }
        }
    }
}
