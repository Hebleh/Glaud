package app.glaud

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import app.glaud.store.Library
import java.io.FileOutputStream
import java.io.IOException

/**
 * Keeps a copy of every recording in the phone's own Recordings/Glaud folder. Android deletes an app's files when the
 * app is uninstalled or its data is cleared, but not these. Glaud can import them again.
 */
class SecondCopy(private val context: Context, private val library: Library) {
    private val files = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val resolver = context.contentResolver

    /** Copies whatever is missing or has changed, such as a recording that was continued. */
    @Synchronized
    fun update() {
        if (!library.settings.value.keepSecondCopy) return
        for (item in library.items.value) {
            if (item.recording.durationMs == null) continue
            attempt { copy(item.recording.id) }
        }
    }

    private fun copy(id: String): Unit = library.audioFile(id).inputStream().use { source ->
        val existing = find(id)
        // A recording only ever grows. If the copy is longer, the original was damaged and the copy is the good one.
        if (existing != null && existing.second >= source.channel.size()) return
        val target = existing?.first ?: resolver.insert(
            files,
            ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "$id.ogg")
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/ogg")
                put(MediaStore.Audio.Media.RELATIVE_PATH, FOLDER)
            },
        ) ?: throw IOException("Could not create the copy")
        resolver.openFileDescriptor(target, "rwt")!!.use { descriptor ->
            val out = FileOutputStream(descriptor.fileDescriptor)
            source.copyTo(out)
            out.fd.sync()
        }
    }

    /** The copy of recording [id] and its size. */
    fun find(id: String): Pair<Uri, Long>? = resolver.query(
        files, arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.SIZE),
        "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ?", arrayOf("$id.ogg", FOLDER), null,
    )?.use { if (it.moveToFirst()) ContentUris.withAppendedId(files, it.getLong(0)) to it.getLong(1) else null }

    /** Only when the recording itself is deleted for good. */
    fun delete(id: String) = attempt { find(id)?.let { resolver.delete(it.first, null, null) } }

    companion object {
        val FOLDER = "${Environment.DIRECTORY_RECORDINGS}/Glaud/"
    }
}
