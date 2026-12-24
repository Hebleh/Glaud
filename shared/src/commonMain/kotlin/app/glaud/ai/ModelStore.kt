package app.glaud.ai

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Pinned to one exact version, and checked after download. */
class ModelFile(val path: String, val url: String, val bytes: Long, val sha256: String)

class ModelPackage(val id: String, val name: String, val description: String, val files: List<ModelFile>) {
    val bytes: Long get() = files.sumOf { it.bytes }
}

/** The language models are in [app.glaud.ai.local.LocalModel]. */
object ModelCatalog {
    private const val HF = "https://huggingface.co"
    private const val PARAKEET = "$HF/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/47ae16ffe8296c615b38407145d645adf5f9e8c0"

    val speech = ModelPackage(
        "speech", "Speech recognition", "Turns recordings into text and tells speakers apart. Works in 25 European languages.",
        listOf(
            ModelFile("parakeet/tokens.txt", "$PARAKEET/tokens.txt", 93939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
            ModelFile("parakeet/decoder.int8.onnx", "$PARAKEET/decoder.int8.onnx", 11845274, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
            ModelFile("parakeet/joiner.int8.onnx", "$PARAKEET/joiner.int8.onnx", 6355277, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
            ModelFile("parakeet/encoder.int8.onnx", "$PARAKEET/encoder.int8.onnx", 653312901, "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8"),
            ModelFile("speaker/silero_vad.onnx", "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx", 643854, "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"),
            ModelFile("speaker/segmentation.onnx", "$HF/csukuangfj/sherpa-onnx-pyannote-segmentation-3-0/resolve/9403a6902bb58e3d5ae8c7e77c3422de279db2e0/model.onnx", 5992913, "220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079"),
            ModelFile("speaker/embedding.onnx", "$HF/csukuangfj/speaker-embedding-models/resolve/7829dca2f727a909e19d85983779c16db91a8f98/wespeaker_en_voxceleb_resnet34_LM.onnx", 26530589, "ce2c5db3fb2c438f1d58de35577c951bc27ea0d41ef74968de4a480a1a59e39b"),
        ),
    )
}

sealed interface ModelState {
    data object Missing : ModelState
    data class Downloading(val progress: Float) : ModelState
    data class Failed(val message: String) : ModelState
    data object Ready : ModelState
}

class ModelStore(val dir: File, private val catalog: List<ModelPackage>) {
    init {
        deleteReplaced()
    }

    private val _states = MutableStateFlow(catalog.associate { it.id to if (isComplete(it)) ModelState.Ready else ModelState.Missing })
    val states: StateFlow<Map<String, ModelState>> = _states.asStateFlow()

    fun isReady(id: String) = _states.value[id] == ModelState.Ready

    fun file(model: ModelPackage) = File(dir, model.files.first().path)

    private fun isComplete(model: ModelPackage) = model.files.all { File(dir, it.path).length() == it.bytes }

    /** Summary models that an earlier version of Glaud used. They are large, and nothing else would ever remove them. */
    private fun deleteReplaced() {
        val wanted = catalog.flatMap { it.files }.flatMap { listOf(File(dir, it.path), File(dir, "${it.path}.part")) }.toSet()
        for (folder in listOf("gemma", "summary")) File(dir, folder).listFiles()?.filter { it !in wanted }?.forEach { it.delete() }
    }

    /** Picks up where an earlier attempt stopped. Cancelling the coroutine pauses the download. */
    suspend fun download(model: ModelPackage) = withContext(Dispatchers.IO) {
        fun set(state: ModelState) = _states.update { it + (model.id to state) }
        var finished = 0L
        set(ModelState.Downloading(0f))
        try {
            for (file in model.files) {
                fetch(file) { set(ModelState.Downloading((finished + it).toFloat() / model.bytes)) }
                finished += file.bytes
            }
            set(ModelState.Ready)
        } catch (e: IOException) {
            set(ModelState.Failed(e.message ?: "Download failed"))
        } finally {
            if (_states.value[model.id] is ModelState.Downloading) set(ModelState.Missing)
        }
    }

    fun delete(model: ModelPackage) {
        for (file in model.files) {
            File(dir, file.path).delete()
            File(dir, "${file.path}.part").delete()
        }
        _states.update { it + (model.id to ModelState.Missing) }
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
                java.io.FileOutputStream(part, resumed).use { output ->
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

    private companion object {
        const val KEEP_FREE_BYTES = 1L shl 30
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
}
