package app.glaud.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.glaud.data.formatTimestamp
import app.glaud.picture.decodePicture
import app.glaud.prompt.pictureLabel
import app.glaud.data.Picture
import app.glaud.data.Recording
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Two at a time, because a phone that is recording has better things to do with its memory. */
private val reading = Dispatchers.IO.limitedParallelism(2)

@Composable
private fun readPicture(file: File, maxSize: Int): ImageBitmap? = produceState<ImageBitmap?>(null, file) {
    value = withContext(reading) { runCatching { decodePicture(file.readBytes(), maxSize) }.getOrNull() }
}.value

/** The pictures of a recording, small, with their times. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PictureStrip(model: AppModel, recording: Recording, pictures: List<Picture> = recording.pictures, onOpen: (Picture) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (picture in pictures) {
            val label = pictureLabel(recording.pictures.indexOf(picture) + 1)
            Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Open $label") { onOpen(picture) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(112.dp, 84.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    readPicture(model.glaud.library.pictureFile(recording.id, picture.file), 320)?.let {
                        Image(it, label, Modifier.size(112.dp, 84.dp), contentScale = ContentScale.Crop)
                    }
                }
                Text(formatTimestamp(picture.atMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

/** One picture, large, and what can be done with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PictureDialog(model: AppModel, recording: Recording, picture: Picture, onPlay: (Long) -> Unit, onClose: () -> Unit) {
    val library = model.glaud.library
    var moving by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val number = recording.pictures.indexOfFirst { it.file == picture.file } + 1
    if (number == 0) return onClose()
    val current = recording.pictures[number - 1]
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 1100.dp), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val image = readPicture(library.pictureFile(recording.id, picture.file), 2560)
                if (image == null) Box(Modifier.fillMaxWidth().height(200.dp)) else Zoomable(image, pictureLabel(number), Modifier.weight(1f, fill = false))
                Text("${pictureLabel(number)} at ${formatTimestamp(current.atMs)}", style = MaterialTheme.typography.titleMedium)
                Hint(current.takenAtMs?.let { "Taken ${dateOf(it)}" } ?: "Nothing says when it was taken.")
                FlowRow {
                    if (recording.durationMs != null) TextButton(onClick = { onClose(); onPlay(current.atMs) }) { Text("Play from here") }
                    TextButton(onClick = { moving = true }) { Text("Move") }
                    TextButton(onClick = { removing = true }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClose) { Text("Close") }
                }
            }
        }
    }
    if (moving) TextDialog("Where does it belong?", formatTimestamp(current.atMs), "Time in the recording, like 12:41", onDismiss = { moving = false }) { text ->
        val atMs = parseTimestamp(text)
        if (atMs == null) model.message = "Write a time like 12:41 or 1:02:03"
        else model.change { library.movePicture(recording.id, picture.file, atMs.coerceAtMost(recording.durationMs ?: Long.MAX_VALUE)); model.glaud.tellComputer(recording.id) }
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove this picture?") },
        text = { Text("It is deleted from this recording for good. If you also have it somewhere else, such as in your gallery, it stays there.") },
        confirmButton = {
            TextButton(onClick = { onClose(); model.change { library.removePicture(recording.id, picture.file); model.glaud.tellComputer(recording.id) } }) {
                Text("Remove", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Keep") } },
    )
}

/** Two fingers make it larger, to read what is on the board. */
@Composable
private fun Zoomable(image: ImageBitmap, label: String, modifier: Modifier) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Image(
        image, label,
        modifier.clipToBounds().pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 6f)
                val room = Offset(size.width * (scale - 1) / 2, size.height * (scale - 1) / 2)
                offset = Offset((offset.x + pan.x).coerceIn(-room.x, room.x), (offset.y + pan.y).coerceIn(-room.y, room.y))
            }
        }.graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
        contentScale = ContentScale.Fit,
    )
}

/** The opposite of [formatTimestamp]. Null if [text] is not a time. */
internal fun parseTimestamp(text: String): Long? {
    val parts = text.trim().split(':', '.').map { it.toIntOrNull()?.takeIf { number -> number >= 0 } ?: return null }
    if (parts.size !in 2..3 || parts.drop(1).any { it > 59 }) return null
    return parts.fold(0L) { sum, part -> sum * 60 + part } * 1000
}
