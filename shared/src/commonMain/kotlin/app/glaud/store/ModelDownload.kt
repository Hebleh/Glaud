package app.glaud.store

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pinned to one exact version, and checked after download. */
class ModelFile(val path: String, val url: String, val bytes: Long, val sha256: String)

/** A model as the user sees it: one name and one download, however many files that is. */
class ModelPackage(val name: String, val description: String, val files: List<ModelFile>) {
    val bytes: Long get() = files.sumOf { it.bytes }
}

sealed interface ModelState {
    data object Missing : ModelState
    data class Downloading(val progress: Float) : ModelState
    data class Failed(val message: String) : ModelState
    data object Ready : ModelState
}

/** Whether [model] is in [dir], and getting it there. */
class ModelDownload(val dir: File, val model: ModelPackage, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(if (isComplete()) ModelState.Ready else ModelState.Missing)
    val state: StateFlow<ModelState> = _state.asStateFlow()
    val isReady: Boolean get() = _state.value == ModelState.Ready
    private var job: Job? = null

    private fun isComplete() = model.files.all { File(dir, it.path).length() == it.bytes }

    /** Picks up where an earlier attempt stopped. */
    fun start() {
        if (job?.isActive != true) job = scope.launch { download() }
    }

    fun pause() {
        job?.cancel()
    }

    fun delete() {
        for (file in model.files) {
            File(dir, file.path).delete()
            File(dir, "${file.path}.part").delete()
        }
        _state.value = ModelState.Missing
    }

    internal suspend fun download() = withContext(Dispatchers.IO) {
        var finished = 0L
        _state.value = ModelState.Downloading(0f)
        try {
            for (file in model.files) {
                fetch(file) { _state.value = ModelState.Downloading((finished + it).toFloat() / model.bytes) }
                finished += file.bytes
            }
            _state.value = ModelState.Ready
        } catch (e: IOException) {
            _state.value = ModelState.Failed(e.message ?: "Download failed")
        } finally {
            if (_state.value is ModelState.Downloading) _state.value = ModelState.Missing
        }
    }

    private suspend fun fetch(file: ModelFile, onBytes: (Long) -> Unit) {
        val target = File(dir, file.path)
        if (target.length() == file.bytes) return
        target.parentFile?.mkdirs()
        val part = File(dir, "${file.path}.part")
        if (part.length() > file.bytes) part.delete()
        // Leaves room for recordings, which matter more than a model.
        if (dir.usableSpace < file.bytes - part.length() + KEEP_FREE_BYTES) throw IOException("Not enough free space")

        if (part.length() < file.bytes) {
            val connection = URI(file.url).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            if (part.length() > 0) connection.setRequestProperty("Range", "bytes=${part.length()}-")
            try {
                val resumed = connection.responseCode == HttpURLConnection.HTTP_PARTIAL
                if (!resumed && connection.responseCode != HttpURLConnection.HTTP_OK) {
                    throw IOException("The download server answered ${connection.responseCode}")
                }
                var done = if (resumed) part.length() else 0
                FileOutputStream(part, resumed).use { output ->
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            onBytes(done)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        if (part.length() < file.bytes) throw IOException("The connection dropped. Try again to continue.")
        if (sha256(part) != file.sha256) {
            part.delete()
            throw IOException("The downloaded file was damaged. Try again.")
        }
        if (!part.renameTo(target)) throw IOException("Could not save the model")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val KEEP_FREE_BYTES = 1L shl 30
    }
}
