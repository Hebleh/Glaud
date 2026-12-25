package app.glaud.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.glaud.Job
import app.glaud.Segment
import app.glaud.Speaker
import app.glaud.Step
import app.glaud.Transcript
import app.glaud.formatTimestamp
import app.glaud.prompt.missingFrom
import app.glaud.prompt.missingNote
import app.glaud.store.Gap
import app.glaud.store.Library
import app.glaud.store.LibraryItem
import app.glaud.store.Picture
import app.glaud.store.Recording

private sealed interface Dialog {
    data object Delete : Dialog
    data class NameSpeaker(val speaker: Speaker) : Dialog
    data class ShowPicture(val picture: Picture) : Dialog
}

@Composable
fun RecordingScreen(model: AppModel, id: String, onBack: (() -> Unit)?) {
    val items by model.glaud.library.items.collectAsState()
    val item = items.find { it.recording.id == id } ?: return EmptyHint("This recording was deleted.")
    val jobs by model.glaud.processor.jobs.collectAsState()
    val job = jobs.find { it.recordingId == id }
    val capacity by model.glaud.processor.capacity.collectAsState()
    val waiting = job != null && !capacity.allows(job)
    var changes by remember(id) { mutableStateOf(0) } // re-reads the transcript after a speaker is named
    val transcript = remember(id, item, changes) { model.glaud.library.transcript(id) }
    val summary = remember(id, item) { model.glaud.library.summary(id) }
    val playback by model.glaud.player.state.collectAsState()
    val recording by model.glaud.recorder.isRecording.collectAsState()
    val running = recording && model.isRunning(id) // someone pressed Continue
    var showTranscript by remember(id) { mutableStateOf(false) }
    var dialog by remember(id) { mutableStateOf<Dialog?>(null) }
    val position = playback?.takeIf { it.recordingId == id }?.positionMs

    fun play(fromMs: Long) = model.glaud.player.play(id, model.glaud.library.audioFile(id), fromMs)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) IconButton(onBack) { Icon(Icons.Back, "Back") }
                Column(Modifier.weight(1f)) {
                    Name(model, item.recording, MaterialTheme.typography.headlineSmall)
                    Text(
                        listOfNotNull(dateOf(item.recording.createdAtMs), item.recording.durationMs?.let(::formatTimestamp), if (running) "Recording" else statusOf(item, job)).joinToString("  ·  "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.recording.durationMs != null) {
                    OutlinedButton(onClick = { if (position != null) model.glaud.player.stop() else play(0) }) {
                        Icon(if (position != null) Icons.Stop else Icons.Play, contentDescription = null, Modifier.size(18.dp))
                        Text(position?.let { " ${formatTimestamp(it)}" } ?: " Play")
                    }
                }
            }
        }
        if (job != null) item {
            if (waiting) WaitingFor(job, if (model.platform.isPhone) "phone" else "computer") { model.glaud.processor.enqueue(id, job.step, asked = true) } else JobProgress(job.progress) { model.glaud.processor.cancel(id) }
        }
        if (job == null) {
            item.recording.error?.let { error -> item { ErrorCard(error) } }
            item.recording.summaryError?.let { error -> item { Hint("The summary did not work out: $error") } }
        }
        missingFrom(item.recording)?.let { missing -> item { Hint("Could not be recorded: $missing") } }
        if (!running) item { Actions(model, item, transcript != null, busy = job != null && !waiting, onDelete = { dialog = Dialog.Delete }) }

        if (summary != null && transcript != null) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!showTranscript, onClick = { showTranscript = false }, label = { Text("Summary") })
                    FilterChip(showTranscript, onClick = { showTranscript = true }, label = { Text("Transcript") })
                }
            }
        }
        val open = { picture: Picture -> dialog = Dialog.ShowPicture(picture) }
        if (summary != null && !showTranscript) {
            if (item.recording.pictures.isNotEmpty()) item { PictureStrip(model, item.recording, onOpen = open) }
            item { Markdown(summary) }
        } else if (transcript != null) {
            transcriptItems(transcript, item, position, onPlay = ::play, onSpeaker = { dialog = Dialog.NameSpeaker(it) }) { PictureStrip(model, item.recording, it, open) }
        } else if (item.recording.pictures.isNotEmpty()) {
            item { PictureStrip(model, item.recording, onOpen = open) }
        }
    }

    when (val open = dialog) {
        null -> Unit
        is Dialog.ShowPicture -> PictureDialog(model, item.recording, open.picture, onPlay = ::play, onClose = { dialog = null })
        is Dialog.NameSpeaker -> TextDialog(
            "Who is ${open.speaker.label}?", open.speaker.name.orEmpty(), "Name", onDismiss = { dialog = null },
            note = "Glaud will recognize this voice in later recordings.",
        ) {
            model.change { model.glaud.library.nameSpeaker(id, open.speaker.id, it) }
            changes++
        }
        Dialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Delete this recording?") },
            text = { Text("You can get it back from Recently deleted for ${Library.KEEP_DELETED_DAYS} days.") },
            confirmButton = {
                TextButton(onClick = { model.delete(id) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Keep") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(model: AppModel, item: LibraryItem, hasTranscript: Boolean, busy: Boolean, onDelete: () -> Unit) {
    val id = item.recording.id
    val settings by model.glaud.library.settings.collectAsState()
    val localModel = model.glaud.localModels?.ready?.collectAsState()?.value == true
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // The text can be shared as soon as it exists, even while speakers are still being told apart.
        if (item.recording.durationMs != null) {
            if (!hasTranscript) {
                if (busy) return@FlowRow
                if (item.recording.sendToComputer) {
                    OutlinedButton(onClick = { model.change { model.glaud.processHere(id, asked = true) } }) { Text(if (model.platform.isPhone) "Transcribe on this phone instead" else "Transcribe on this computer instead") }
                } else {
                    Button(onClick = { model.change { model.glaud.processHere(id, asked = true) } }) { Text("Transcribe") }
                    settings.computer?.let { OutlinedButton(onClick = { model.change { model.glaud.sendToComputer(id) } }) { Text("Send to ${it.name}") } }
                }
            } else {
                Button(onClick = { model.sendToChat(id) }) { Text("Summarize in ${settings.chatApp.label}") }
                OutlinedButton(onClick = { model.sendFileToChat(id) }) { Text(if (model.platform.isPhone) "Share as one file" else "Copy as one file") }
                if (localModel && !busy) OutlinedButton(onClick = { model.glaud.processor.enqueue(id, Step.Summarize, asked = true) }) {
                    Text(if (item.hasSummary) "Summarize again" else "Summarize on this device")
                }
                OutlinedButton(onClick = { model.exportNotes(id) }) { Text("Export notes") }
            }
        }
        if (item.recording.durationMs != null) {
            val preparing = model.preparing
            OutlinedButton(onClick = { model.sendAudioToChat(id) }, enabled = preparing == null) {
                Text(if (preparing == null) "Send audio to ${settings.chatApp.label}" else "Preparing the audio, ${(preparing * 100).toInt()}%")
            }
            if (model.canContinue(item.recording)) OutlinedButton(onClick = { model.platform.continueRecording(id) }) { Text("Continue recording") }
        }
        OutlinedButton(onClick = model.platform::choosePictures) { Text("Add pictures") }
        if (model.platform.canPastePictures) OutlinedButton(onClick = { model.platform.pastePictures() }) { Text("Paste picture") }
        TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun JobProgress(progress: Float?, onCancel: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    if (progress == null) {
        Text("Waiting. Work pauses while you are recording.", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        LinearProgressIndicator({ progress }, Modifier.weight(1f))
    }
    TextButton(onCancel) { Text("Cancel") }
}

/** Shown while the [device] saves power. */
@Composable
private fun WaitingFor(job: Job, device: String, onNow: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
        when (job.step) {
            Step.Transcribe -> "The transcript waits, because the battery is low or the $device is hot."
            Step.LabelSpeakers -> "Who said what is added while the $device charges and stays cool. It takes a lot of power."
            Step.Summarize -> "The summary is written while the $device charges and stays cool. It takes a lot of power."
        },
        Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onNow) { Text("Do it now") }
}

@Composable
private fun ErrorCard(text: String) = Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
    Text(text, Modifier.fillMaxWidth().padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer)
}

private fun androidx.compose.foundation.lazy.LazyListScope.transcriptItems(
    transcript: Transcript, item: LibraryItem, position: Long?, onPlay: (Long) -> Unit, onSpeaker: (Speaker) -> Unit,
    showPictures: @Composable (List<Picture>) -> Unit,
) {
    if (transcript.segments.isEmpty()) {
        item { Text("No speech was found in this recording.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    item { NotSpoken(item.recording, 0, transcript.segments.firstOrNull()?.startMs ?: Long.MAX_VALUE, showPictures) }
    itemsIndexed(transcript.segments) { index, segment ->
        val end = transcript.segments.getOrNull(index + 1)?.startMs ?: Long.MAX_VALUE
        val from = if (index == 0) 0 else segment.startMs
        val speaker = transcript.speakers.find { it.id == segment.speaker }
        SegmentRow(
            segment,
            speaker?.takeIf { transcript.speakers.size > 1 || it.name != null },
            showSpeaker = index == 0 || transcript.segments[index - 1].speaker != segment.speaker,
            marked = item.recording.marks.any { it.atMs in from until end },
            playing = position != null && position in from until end,
            onPlay = { onPlay(segment.startMs) },
            onSpeaker = onSpeaker,
        )
        NotSpoken(item.recording, segment.startMs, end, showPictures)
    }
}

/** The pictures from this part of a recording, and what is missing there, in their order. */
@Composable
private fun NotSpoken(recording: Recording, fromMs: Long, untilMs: Long, showPictures: @Composable (List<Picture>) -> Unit) {
    var shownUntil = fromMs
    for (gap in recording.missing.filter { it.atMs in fromMs until untilMs } + null) {
        val next = gap?.atMs ?: untilMs
        val pictures = recording.pictures.filter { it.atMs in shownUntil until next }
        if (pictures.isNotEmpty()) Box(Modifier.padding(start = 64.dp, top = 4.dp, bottom = 4.dp)) { showPictures(pictures) }
        if (gap != null) MissingRow(gap)
        shownUntil = next
    }
}

@Composable
private fun MissingRow(gap: Gap) = Row(Modifier.padding(vertical = 4.dp)) {
    Text(formatTimestamp(gap.atMs), Modifier.width(64.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(missingNote(gap), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun SegmentRow(
    segment: Segment, speaker: Speaker?, showSpeaker: Boolean, marked: Boolean, playing: Boolean, onPlay: () -> Unit, onSpeaker: (Speaker) -> Unit,
) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Play from here", onClick = onPlay).padding(vertical = 4.dp),
) {
    Column(Modifier.width(64.dp)) {
        Text(formatTimestamp(segment.startMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (marked) Icon(Icons.Star, "Marked as important", Modifier.size(18.dp), tint = MarkAmber)
    }
    Column(Modifier.weight(1f)) {
        if (speaker != null && showSpeaker) {
            Text(
                speaker.label, Modifier.clickable(onClickLabel = "Name this speaker") { onSpeaker(speaker) }.padding(bottom = 2.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            segment.text, style = MaterialTheme.typography.bodyLarge, fontWeight = if (playing) FontWeight.Medium else FontWeight.Normal,
            color = if (playing) MaterialTheme.colorScheme.primary else Color.Unspecified,
        )
    }
}
