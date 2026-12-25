package app.glaud.store

import app.glaud.attempt
import java.io.File
import java.io.FileOutputStream
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer

/** A value that is kept in a JSON file. A missing or damaged file counts as [default]. */
class StoredValue<T>(private val file: File, private val serializer: KSerializer<T>, default: T) {
    private val _value = MutableStateFlow(file.readJson(serializer) ?: default)
    val value: StateFlow<T> = _value.asStateFlow()

    /** On a full storage the change still counts, but only until the app is closed. */
    @Synchronized
    fun update(change: (T) -> T) {
        val changed = change(_value.value)
        _value.value = changed
        attempt { file.writeJson(serializer, changed) }
    }
}

/** Null if the file is missing or damaged. */
internal fun <T> File.readJson(serializer: KSerializer<T>): T? =
    if (exists()) runCatching { Library.JSON.decodeFromString(serializer, readText()) }.getOrNull() else null

internal fun <T> File.writeJson(serializer: KSerializer<T>, value: T) = writeAtomically(Library.JSON.encodeToString(serializer, value))

/** The file has either its old content or all of the new one, whatever happens in between. */
internal fun File.writeAtomically(text: String) = writeAtomically(text.encodeToByteArray())

internal fun File.writeAtomically(content: ByteArray) {
    val temp = File(parentFile, "$name.tmp")
    FileOutputStream(temp).use {
        it.write(content)
        it.fd.sync() // otherwise a dead battery can leave an empty file under the final name
    }
    // Windows refuses while anything has the file open, such as a virus scanner or Glaud itself. That passes within moments.
    patiently {
        Files.move(temp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}

internal fun File.deletePatiently() {
    try {
        patiently { Files.deleteIfExists(toPath()) }
    } catch (_: FileSystemException) {
        // The recording is already saved; do not turn a cleanup failure into a recording error.
    }
}

private fun patiently(block: () -> Unit) {
    for (attempt in 1..MOVE_ATTEMPTS) {
        try {
            block()
            return
        } catch (e: FileSystemException) {
            if (attempt == MOVE_ATTEMPTS) throw e
            Thread.sleep(50)
        }
    }
}

private const val MOVE_ATTEMPTS = 20 // one second
