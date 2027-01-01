package app.glaud.store

import app.glaud.data.attempt
import app.glaud.data.forceOntoStorage
import java.io.File
import java.io.FileOutputStream
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer

/** A value that is kept in a JSON file. A missing or damaged file counts as [default]. Most of the app only gets to see the [visible] part. */
class StoredValue<T>(private val file: File, private val serializer: KSerializer<T>, default: T, private val visible: (T) -> T = { it }) {
    /** Including what is not visible. */
    @Volatile var everything: T = file.readJson(serializer) ?: default
        private set
    private val _value = MutableStateFlow(visible(everything))
    val value: StateFlow<T> = _value.asStateFlow()

    /** On a full storage the change still counts, but only until the app is closed. */
    @Synchronized
    fun update(change: (T) -> T) {
        val changed = change(everything)
        everything = changed
        _value.value = visible(changed)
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
        temp.forceOntoStorage(it.fd) // otherwise a dead battery can leave an empty file under the final name
    }
    patiently { Files.move(temp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
}

/** Leaves the file where it is if nothing helps, because a recording that is already saved must not end with an error. */
internal fun File.deletePatiently() {
    try {
        patiently { Files.deleteIfExists(toPath()) }
    } catch (_: FileSystemException) {
    }
}

/** Windows refuses while anything has the file open, such as a virus scanner or Glaud itself. That passes within moments. */
private fun patiently(block: () -> Unit) {
    for (attempt in 1..ATTEMPTS) {
        try {
            block()
            return
        } catch (e: FileSystemException) {
            if (attempt == ATTEMPTS) throw e
            Thread.sleep(50)
        }
    }
}

private const val ATTEMPTS = 20 // one second
