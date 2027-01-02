package app.glaud.recording

import app.glaud.audio.PcmSource
import app.glaud.data.ClockPoint
import app.glaud.data.Folder
import app.glaud.data.Gap
import app.glaud.data.Mark
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.attempt
import app.glaud.store.Library
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One recording at a time, saved to the library as it happens. Shared by the phone and the computers. */
class Recorder(
    private val library: Library,
    private val scope: CoroutineScope,
    private val onSaved: (Recording) -> Unit,
) {
    private val _live = MutableStateFlow<LiveRecording?>(null)
    val live: StateFlow<LiveRecording?> = _live.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _level = MutableStateFlow(0f)
    /** Current loudness from 0 to 1. Apart from [live], so that only the level meter is drawn again when it changes. */
    val level: StateFlow<Float> = _level.asStateFlow()

    /** How far the running recording is right now. What [live] says can be a second old. */
    val positionMs: Long get() = engine?.savedMs ?: 0

    /** Told when a recording ended without saving anything, or could not be completed. */
    var onProblem: (String) -> Unit = {}

    @Volatile private var engine: RecordingEngine? = null
    private var updates: Job? = null

    /** Does nothing if a recording is already running. */
    @Synchronized
    fun start(kind: RecordingKind, folder: Folder? = null, openSource: () -> PcmSource) {
        if (_isRecording.value) return
        val source = openSource() // may throw, before anything is created
        begin(source, openSource) { library.create(kind, folder = folder) }
    }

    /** Adds to a recording that was interrupted, or stopped too early. */
    @Synchronized
    fun resume(id: String, openSource: () -> PcmSource) {
        if (_isRecording.value) return
        val before = library.get(id) ?: return
        val source = openSource()
        begin(source, openSource, continuing = before) {
            val stoppedAt = library.audioFile(id).takeIf { it.exists() }?.lastModified() ?: before.createdAtMs
            val lost = (System.currentTimeMillis() - stoppedAt).coerceAtLeast(0)
            before.copy(durationMs = null, error = null, gaps = before.gaps + Gap(before.durationMs ?: 0, lost)).also(library::add)
        }
    }

    private fun begin(source: PcmSource, openSource: () -> PcmSource, continuing: Recording? = null, prepare: () -> Recording) {
        val recording = try {
            try {
                prepare()
            } catch (_: java.io.IOException) {
                library.freeSpace()
                prepare()
            }
        } catch (e: Exception) {
            source.close()
            throw e
        }
        val id = recording.id
        val noteGap = { gap: Gap -> library.update(id) { it.copy(gaps = it.gaps + gap) } }
        val noteClock = { atMs: Long, timeMs: Long -> library.update(id) { it.copy(clock = it.clock + ClockPoint(atMs, timeMs)) } }
        val engine = RecordingEngine(id, library.audioFile(id), source, openSource, library::freeSpace, continuesAtMs = continuing?.let { it.durationMs ?: 0 }, onGap = noteGap, onClock = noteClock, onLevel = { _level.value = it }) { duration, error ->
            finished(id, duration, continuing, error)
        }
        this.engine = engine
        val marked = (recording.marks - recording.notes).size // before it was continued
        _live.value = engine.state.value.copy(markCount = marked)
        _isRecording.value = true
        updates = scope.launch { engine.state.collect { if (_isRecording.value) _live.value = it.copy(markCount = marked + it.markCount) } }
        val cutShort = library.interrupted?.takeIf { it != id }?.let(library::get)
        attempt { library.setActive(id) }
        engine.start()
        // One that died earlier, and that nobody continued, is complete now.
        if (cutShort?.durationMs != null) scope.launch { attempt { onSaved(cutShort) } }
    }

    /** Stops and waits until everything is saved, normally a fraction of a second. */
    fun stop() {
        engine?.stop()
    }

    fun setPaused(paused: Boolean) {
        engine?.setPaused(paused)
    }

    /** Flags this moment. Saved at once, so it survives even if the app is killed. */
    fun mark() {
        val engine = engine?.takeIf { _isRecording.value } ?: return
        val mark = Mark(engine.mark())
        try {
            library.update(engine.state.value.id) { it.copy(marks = it.marks + mark) }
        } catch (_: java.io.IOException) {
            onProblem("Storage is full, so that mark was not saved. The recording goes on.")
        }
    }

    /** Runs on the recording thread. Whatever fails here, the audio is already saved and the next recording must be able to start. */
    private fun finished(id: String, durationMs: Long, continuing: Recording?, error: Throwable?) {
        updates?.cancel()
        engine = null
        attempt { library.setActive(null) } // it was stopped on purpose, so it must not come back whatever happens next
        try {
            if (durationMs < 1_000 && continuing == null) {
                if (error != null) onProblem("Nothing was recorded: ${error.message ?: error}")
                library.discard(id) // an accidental tap
            } else {
                // If continuing never got anywhere, what was there before still is.
                val length = maxOf(durationMs, continuing?.durationMs ?: 0).takeIf { it > 0 }
                library.update(id) {
                    it.copy(durationMs = length, error = error?.let { e -> "The last seconds may be missing: ${e.message ?: e}" })
                }
            }
        } catch (e: Exception) {
            onProblem("The audio is saved, but its details are not: ${e.message ?: e}")
        } finally {
            _live.value = null
            _isRecording.value = false
        }
        attempt { library.get(id)?.let(onSaved) }
    }
}
