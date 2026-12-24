package app.glaud.audio

import app.glaud.store.Library
import app.glaud.store.Mark
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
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

    private var engine: RecordingEngine? = null
    private var updates: Job? = null

    /** Does nothing if a recording is already running. */
    @Synchronized
    fun start(kind: RecordingKind, openSource: () -> PcmSource) {
        if (_isRecording.value) return
        val source = openSource() // may throw, before anything is created
        _isRecording.value = true
        val recording = library.create(kind)
        val engine = RecordingEngine(recording.id, library.audioFile(recording.id), source) { duration, error ->
            finished(recording.id, duration, error)
        }
        this.engine = engine
        _live.value = engine.state.value
        updates = scope.launch { engine.state.collect { if (_isRecording.value) _live.value = it } }
        engine.start()
    }

    fun stop() {
        engine?.stop()
    }

    fun setPaused(paused: Boolean) {
        engine?.setPaused(paused)
    }

    /** Flags this moment. Saved at once, so it survives even if the app is killed. */
    fun mark(note: String = "") {
        val engine = engine?.takeIf { _isRecording.value } ?: return
        val mark = Mark(engine.mark(), note)
        library.update(engine.state.value.id) { it.copy(marks = it.marks + mark) }
    }

    private fun finished(id: String, durationMs: Long, error: Throwable?) {
        updates?.cancel()
        engine = null
        if (durationMs < 1_000) {
            library.delete(id) // an accidental tap
        } else {
            library.update(id) {
                it.copy(durationMs = durationMs, error = error?.let { e -> "Recording stopped early: ${e.message ?: e}" })
            }
        }
        _live.value = null
        _isRecording.value = false
        library.get(id)?.let(onSaved)
    }
}
