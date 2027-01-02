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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.glaud.data.Gap
import app.glaud.data.LibraryItem
import app.glaud.data.Mark
import app.glaud.data.Picture
import app.glaud.data.Recording
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import app.glaud.data.formatTimestamp
import app.glaud.prompt.missingFrom
import app.glaud.prompt.missingNote
import app.glaud.store.Library
import app.glaud.work.Step

private sealed interface Dialog {
    data object Delete : Dialog
    data object Combine : Dialog
    data class NameSpeaker(val speaker: Speaker) : Dialog
    data class ShowPicture(val picture: Picture) : Dialog
    data class ChangeNote(val note: Mark) : Dialog
}

@Composable
fun RecordingScreen(model: AppModel, id: String, onBack: (() -> Unit)?) {
    val items by model.glaud.library.items.collectAsStateWithLifecycle()
    val item = items.find { it.recording.id == id } ?: return EmptyHint("This recording was deleted.")
    val others = items.map { it.recording }.filter { it.id != id && it.durationMs != null }
    val jobs by model.glaud.processor.jobs.collectAsStateWithLifecycle()
    val job = jobs.find { it.recordingId == id }
    val voices by model.glaud.library.voices.all.collectAsStateWithLifecycle()
    val transcript = remember(id, item, voices) { model.glaud.library.transcript(id) }
    val summary = remember(id, item) { model.glaud.library.summary(id) }
    val playback by model.glaud.player.state.collectAsStateWithLifecycle()
    val recording by model.glaud.recorder.isRecording.collectAsStateWithLifecycle()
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
                    val folder = item.recording.folder?.name?.takeIf { it !in item.recording.title }
                    Text(
                        listOfNotNull(folder, dateOf(item.recording.createdAtMs), item.recording.durationMs?.let(::formatTimestamp), if (running) "Recording" else statusOf(item, job)).joinToString("  ·  "),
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
        job?.let { item { JobProgress(it.progress) { model.glaud.processor.cancel(id) } } }
        if (job == null) {
            item.recording.error?.let { error -> item { ErrorCard(error) } }
            item.recording.summaryError?.let { error -> item { Hint("The summary did not work out: $error") } }
        }
        val readsTranscript = transcript != null && (summary == null || showTranscript)
        if (readsTranscript) missingFrom(item.recording)?.let { missing -> item { Hint("Could not be recorded: $missing") } }
        val combine = { dialog = Dialog.Combine }.takeIf { !recording }
        if (!running) item { Actions(model, item, transcript != null, busy = job != null, combine, onDelete = { dialog = Dialog.Delete }) }
        if (!running) item { NoteField(model, id, position ?: item.recording.durationMs ?: 0) }
        if (!running && job == null && transcript != null && item.recording.hasTermsAfter(transcript)) item { NewTerms(model, item.recording) }
        if (!running && transcript != null) item { WhoIsWho(model, item.recording, transcript, onPlay = ::play) }

        if (summary != null && transcript != null) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!showTranscript, onClick = { showTranscript = false }, label = { Text("Summary") })
                    FilterChip(showTranscript, onClick = { showTranscript = true }, label = { Text("Transcript") })
                }
            }
        }
        val show = { picture: Picture -> dialog = Dialog.ShowPicture(picture) }
        val change = { note: Mark -> dialog = Dialog.ChangeNote(note) }
        if (transcript != null && readsTranscript) {
            transcriptItems(transcript, item, position, onPlay = ::play, onSpeaker = { dialog = Dialog.NameSpeaker(it) }, change) { PictureStrip(model, item.recording, it, show) }
        } else {
            if (item.recording.pictures.isNotEmpty()) item { PictureStrip(model, item.recording, onOpen = show) }
            item { Column { NotSpoken(item.recording.copy(pictures = emptyList()), -1, Long.MAX_VALUE, change) {} } }
            if (summary != null) item { Markdown(summary) }
        }
    }

    when (val open = dialog) {
        null -> Unit
        is Dialog.ChangeNote -> NoteDialog(model, item.recording, open.note, onDismiss = { dialog = null })
        is Dialog.ShowPicture -> PictureDialog(model, item.recording, open.picture, onPlay = ::play, onClose = { dialog = null })
        is Dialog.NameSpeaker -> transcript?.let { SpeakerDialog(model, item.recording, it, open.speaker, onDismiss = { dialog = null }) }
        Dialog.Combine -> CombineDialog(model, item.recording, others, onDismiss = { dialog = null })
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
private fun Actions(model: AppModel, item: LibraryItem, hasTranscript: Boolean, busy: Boolean, onCombine: (() -> Unit)?, onDelete: () -> Unit) {
    val id = item.recording.id
    val settings by model.glaud.library.settings.collectAsStateWithLifecycle()
    val localModel = model.glaud.localModels?.ready?.collectAsStateWithLifecycle()?.value == true
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // The text can be shared as soon as it exists, even while speakers are still being told apart.
        if (item.recording.durationMs != null) {
            if (!hasTranscript) {
                if (busy) return@FlowRow
                if (item.recording.sendToComputer) {
                    OutlinedButton(onClick = { model.change { model.glaud.processHere(id) } }) { Text("Transcribe on this device instead") }
                } else {
                    Button(onClick = { model.change { model.glaud.processHere(id) } }) { Text("Transcribe") }
                    settings.computer?.let { OutlinedButton(onClick = { model.change { model.glaud.sendToComputer(id) } }) { Text("Send to ${it.name}") } }
                }
            } else {
                Button(onClick = { model.sendToChat(id) }) { Text("Summarize in ${settings.chatApp.label}") }
                OutlinedButton(onClick = { model.sendFileToChat(id) }) { Text(if (model.platform.isPhone) "Share as one file" else "Copy as one file") }
                if (localModel && !busy) OutlinedButton(onClick = { model.glaud.processor.enqueue(id, Step.Summarize) }) {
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
            if (onCombine != null) OutlinedButton(onCombine) { Text("Combine with another one") }
        }
        OutlinedButton(onClick = model.platform::choosePictures) { Text("Add pictures") }
        if (model.platform.canPastePictures) OutlinedButton(onClick = { model.platform.pastePictures() }) { Text("Paste picture") }
        TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    }
}

/** For a transcript that was not checked for all names and terms of its folder. */
@Composable
private fun NewTerms(model: AppModel, recording: Recording) = Column {
    if (recording.sendToComputer) return@Column Hint("Your computer writes the transcript again, with the new names and terms.")
    Hint("This folder has names and terms that were added after the transcript was written.")
    OutlinedButton(onClick = { model.change { model.glaud.transcribeAgain(recording.id) } }) { Text("Transcribe again") }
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

@Composable
private fun ErrorCard(text: String) = Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
    Text(text, Modifier.fillMaxWidth().padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer)
}

private fun androidx.compose.foundation.lazy.LazyListScope.transcriptItems(
    transcript: Transcript, item: LibraryItem, position: Long?, onPlay: (Long) -> Unit, onSpeaker: (Speaker) -> Unit, onNote: (Mark) -> Unit,
    showPictures: @Composable (List<Picture>) -> Unit,
) {
    val stars = item.recording.marks - item.recording.notes
    if (transcript.segments.isEmpty()) {
        item { Text("No speech was found in this recording.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    item { NotSpoken(item.recording, -1, transcript.segments.firstOrNull()?.startMs ?: Long.MAX_VALUE, onNote, showPictures) }
    itemsIndexed(transcript.segments) { index, segment ->
        val end = transcript.segments.getOrNull(index + 1)?.startMs ?: Long.MAX_VALUE
        val from = if (index == 0) 0 else segment.startMs
        val speaker = transcript.speakers.find { it.id == segment.speaker }
        SegmentRow(
            segment,
            speaker?.takeIf { transcript.speakers.size > 1 || it.name != null },
            showSpeaker = index == 0 || transcript.segments[index - 1].speaker != segment.speaker,
            marked = stars.any { it.atMs in from until end },
            playing = position != null && position in from until end,
            onPlay = { onPlay(segment.startMs) },
            onSpeaker = onSpeaker,
        )
        NotSpoken(item.recording, segment.startMs, end, onNote, showPictures)
    }
}

/** What is missing after [afterMs] and up to [untilMs], and the notes and pictures from there. In the same order as in [app.glaud.prompt.transcriptLines]. */
@Composable
private fun NotSpoken(recording: Recording, afterMs: Long, untilMs: Long, onNote: (Mark) -> Unit, showPictures: @Composable (List<Picture>) -> Unit) {
    val all = (recording.missing.map { it.atMs to it } + recording.notes.map { it.atMs to it } + recording.pictures.map { it.atMs to it })
        .filter { it.first > afterMs && it.first <= untilMs }.sortedBy { it.first }.map { it.second }
    for ((index, one) in all.withIndex()) {
        when (one) {
            is Gap -> MissingRow(one, onAsk = { onNote(Mark(one.atMs)) }.takeIf { recording.notes.none { it.atMs == one.atMs } })
            is Mark -> NoteRow(one) { onNote(one) }
            is Picture -> if (all.getOrNull(index - 1) !is Picture) Box(Modifier.padding(start = 64.dp, top = 4.dp, bottom = 4.dp)) {
                showPictures(all.drop(index).takeWhile { it is Picture }.filterIsInstance<Picture>())
            }
        }
    }
}

/** With [onAsk], the listener can write what was missed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MissingRow(gap: Gap, onAsk: (() -> Unit)?) = Row(
    if (onAsk == null) Modifier.padding(vertical = 4.dp) else Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onAsk).padding(vertical = 4.dp),
) {
    Text(formatTimestamp(gap.atMs), Modifier.width(64.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(missingNote(gap), color = MaterialTheme.colorScheme.error)
        if (onAsk != null) Text("What was missed?", color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun SegmentRow(
    segment: Segment, speaker: Speaker?, showSpeaker: Boolean, marked: Boolean, playing: Boolean, onPlay: () -> Unit, onSpeaker: (Speaker) -> Unit,
) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Play from here", onClick = onPlay)
        .semantics { if (marked) stateDescription = "Marked as important" }.padding(vertical = 4.dp),
) {
    Column(Modifier.width(64.dp)) {
        Text(formatTimestamp(segment.startMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (marked) Icon(Icons.Star, contentDescription = null, Modifier.size(18.dp), tint = MarkAmber)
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
