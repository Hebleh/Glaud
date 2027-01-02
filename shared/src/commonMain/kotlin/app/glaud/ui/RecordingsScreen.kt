package app.glaud.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.glaud.audio.Signal
import app.glaud.data.Folder
import app.glaud.data.LibraryItem
import app.glaud.data.Mark
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.defaultTitle
import app.glaud.data.formatTimestamp
import app.glaud.recording.LiveRecording
import app.glaud.store.ModelState
import app.glaud.work.Job
import app.glaud.work.Step
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
fun RecordingsScreen(model: AppModel) {
    val items by model.glaud.library.items.collectAsStateWithLifecycle()
    val jobs by model.glaud.processor.jobs.collectAsStateWithLifecycle()
    val live by model.glaud.recorder.live.collectAsStateWithLifecycle()
    val speechModel by model.glaud.speechModel.state.collectAsStateWithLifecycle()
    val settings by model.glaud.library.settings.collectAsStateWithLifecycle()
    val trash by model.glaud.library.trash.collectAsStateWithLifecycle()
    val folders by model.glaud.library.folders.all.collectAsStateWithLifecycle()
    var showTrash by remember { mutableStateOf(false) }
    var addingFolder by remember { mutableStateOf(false) }
    val folder = folders.find { it.isCalled(model.openFolder) }
    val shown = items.filter { it.recording.folder?.name == folder?.name && it.recording.id != live?.id }

    // A folder opens at its top, because that is where the record button is, however far down it was in the list of folders.
    val ofFolders = rememberLazyListState()
    val inFolder = key(folder?.name) { rememberLazyListState() }

    LazyColumn(Modifier.fillMaxSize(), if (folder == null) ofFolders else inFolder, PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (folder != null) item { FolderTitle(model, folder, shown.map { it.recording }) }
        item {
            val current = live
            if (current == null) StartPanel(model, folder) else LivePanel(model, current, items.find { it.recording.id == current.id }?.recording)
            Spacer(Modifier.height(12.dp))
        }
        if (folder != null && live == null) item { PeopleCard(model, folder) }
        items(model.platform.obstacles) { HintCard(it.text, it.button, warning = true, it.remove) }
        if (speechModel != ModelState.Ready && settings.computer == null) {
            item {
                val phone = if (model.platform.isPhone) " or pair a computer" else ""
                HintCard("You can record now. To get transcripts, download the speech model$phone.", "Open settings") { model.tab = Tab.Settings }
            }
        }
        if (folder == null) {
            item { Heading("Folders", "New folder") { addingFolder = true } }
            if (folders.isEmpty()) item { Empty("Make one for each class or meeting, and record in it. Glaud then knows what a recording is about, and who speaks there.") }
            items(folders, key = { "folder ${it.name}" }) { row ->
                FolderRow(row, items.map { it.recording }.filter { it.folder?.name == row.name }, jobs) { model.openFolder = row.name }
            }
            if (shown.isNotEmpty() && folders.isNotEmpty()) item { Heading("Not in a folder") }
        } else if (shown.isEmpty()) {
            item { Empty("Recordings appear here, with their transcripts.") }
        }
        items(shown, key = { it.recording.id }) { item ->
            RecordingRow(item, jobs.find { it.recordingId == item.recording.id }, item.recording.id == model.openRecording) {
                model.open(item.recording.id)
            }
        }
        if (trash.isNotEmpty() && folder == null) {
            item { TextButton(onClick = { showTrash = !showTrash }) { Text("Recently deleted (${trash.size})") } }
            if (showTrash) items(trash, key = { "deleted-${it.id}" }) { DeletedRow(it, model) }
        }
    }
    if (addingFolder) FolderDialog(model, null, onDismiss = { addingFolder = false }) { model.openFolder = it.name }
}

@Composable
private fun Heading(title: String, button: String? = null, onClick: () -> Unit = {}) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleMedium)
    if (button != null) TextButton(onClick) {
        Icon(Icons.Add, contentDescription = null, Modifier.size(18.dp))
        Text(" $button")
    }
}

@Composable
private fun Empty(text: String) = Text(text, Modifier.padding(horizontal = 4.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun DeletedRow(recording: Recording, model: AppModel) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    var asking by remember { mutableStateOf(false) }
    Text(recording.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = { model.change { model.glaud.library.restore(recording.id) } }) { Text("Restore") }
    TextButton(onClick = { asking = true }) { Text("Delete now", color = MaterialTheme.colorScheme.error) }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Delete it for good?") },
        text = { Text("\"${recording.title}\" and its second copy will be gone. This cannot be undone.") },
        confirmButton = {
            TextButton(onClick = { asking = false; model.glaud.library.deleteForever(recording.id) }) { Text("Delete for good", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Keep") } },
    )
}

@Composable
private fun Panel(content: @Composable () -> Unit) = Surface(
    Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}

@Composable
private fun StartPanel(model: AppModel, folder: Folder?) = Panel {
    val settings by model.glaud.library.settings.collectAsStateWithLifecycle()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (kind in RecordingKind.entries) {
            FilterChip(
                selected = settings.defaultKind == kind,
                onClick = { model.glaud.library.updateSettings { it.copy(defaultKind = kind) } },
                label = { Text(kind.label) },
            )
        }
    }
    Button(
        onClick = { model.platform.startRecording(settings.defaultKind, folder) },
        modifier = Modifier.fillMaxWidth().height(56.dp),
        colors = ButtonDefaults.buttonColors(RecordRed, Color.White),
    ) {
        Icon(Icons.Mic, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        val name = folder?.let { " " + defaultTitle(settings.defaultKind, Instant.now(), it) }.orEmpty()
        Text("Record$name", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (model.platform.canRecordComputerAudio) {
        val kind = settings.defaultKind
        val on = kind in settings.computerAudioFor
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Include this computer's sound, for calls and online classes", Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
            Switch(on, { model.glaud.library.updateSettings { it.copy(computerAudioFor = if (on) it.computerAudioFor - kind else it.computerAudioFor + kind) } })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (model.platform.isPhone) "Keeps recording with the screen off" else "Keeps recording when you close the window",
            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = model.platform::importAudio) { Text("Import audio") }
    }
}

/** Moves ten times a second for as long as a class takes. So it has no animation, and only draws itself again. */
@Composable
private fun LevelMeter(loudness: StateFlow<Float>, color: Color) {
    val level = loudness.collectAsStateWithLifecycle()
    Box(
        Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
            .drawBehind { drawRect(color, size = size.copy(width = size.width * level.value)) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LivePanel(model: AppModel, live: LiveRecording, recording: Recording?) = Panel {
    val recorder = model.glaud.recorder
    var changing by remember { mutableStateOf<Mark?>(null) }
    if (recording != null) Name(model, recording, MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(if (live.paused) MaterialTheme.colorScheme.outline else RecordRed))
        Spacer(Modifier.width(10.dp))
        Text(formatTimestamp(live.elapsedMs), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        if (live.markCount > 0) {
            Icon(Icons.Star, contentDescription = null, Modifier.size(18.dp), tint = MarkAmber)
            Text(" ${live.markCount}")
        }
        if (!recording?.pictures.isNullOrEmpty()) {
            Icon(Icons.Picture, "Pictures", Modifier.padding(start = 12.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(" ${recording.pictures.size}")
        }
    }
    LevelMeter(recorder.level, if (live.signal == Signal.Good) MaterialTheme.colorScheme.primary else MarkAmber)
    Text(
        when {
            live.problem != null -> live.problem.message
            live.paused -> "Paused. Nothing is being recorded."
            live.signal == Signal.Silent -> "No sound is coming in${live.microphoneName?.let { " from $it" }.orEmpty()}. Another app may be using the microphone."
            live.signal == Signal.Quiet -> "The voice is very quiet. Move closer if you can. Glaud will boost it either way."
            else -> "Recording" + live.microphoneName?.let { " with $it" }.orEmpty()
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (live.problem != null || live.paused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (live.computerHeard != null && !live.paused) {
        Text(
            if (live.computerHeard) "This computer's sound is recorded too." else "No sound from this computer yet.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { recorder.mark() }, Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
            Icon(Icons.Star, contentDescription = null, Modifier.size(18.dp), tint = MarkAmber)
            Text(" Mark")
        }
        OutlinedButton(onClick = { recorder.setPaused(!live.paused) }, Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
            Text(if (live.paused) "Resume" else "Pause")
        }
        Button(onClick = { model.glaud.scope.launch { recorder.stop() } }, Modifier.weight(1f), colors = ButtonDefaults.buttonColors(RecordRed, Color.White), contentPadding = PaddingValues(8.dp)) {
            Icon(Icons.Stop, contentDescription = null, Modifier.size(18.dp))
            Text(" Stop")
        }
    }
    if (recording != null) TalkingChips(model, live, recording)
    NoteField(model, live.id, live.elapsedMs)
    if (recording != null) for (note in recording.notes.reversed()) NoteRow(note) { changing = note }
    changing?.let { NoteDialog(model, recording!!, it, onDismiss = { changing = null }) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
        if (model.platform.isPhone) OutlinedButton(onClick = model.platform::takePicture, contentPadding = PaddingValues(horizontal = 16.dp)) {
            Icon(Icons.Camera, contentDescription = null, Modifier.size(18.dp))
            Text("  Take photo")
        }
        OutlinedButton(onClick = model.platform::choosePictures, contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Add pictures") }
        if (model.platform.canPastePictures) OutlinedButton(onClick = { model.platform.pastePictures() }, contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Paste picture") }
        model.platform.pictureHint?.let { Box(Modifier.height(40.dp), contentAlignment = Alignment.CenterStart) { Hint(it) } }
    }
}

@Composable
private fun HintCard(text: String, button: String, warning: Boolean = false, onClick: () -> Unit) = Surface(
    Modifier.fillMaxWidth().padding(bottom = 12.dp), shape = RoundedCornerShape(16.dp),
    color = if (warning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text)
        TextButton(onClick, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current), contentPadding = PaddingValues(0.dp)) {
            Text(button, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun RecordingRow(item: LibraryItem, job: Job?, selected: Boolean, onClick: () -> Unit) {
    val recording = item.recording.into(null) // in a folder, most of them would have the same name
    Surface(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(recording.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(dateOf(recording.createdAtMs).takeIf { !recording.isUnnamed }, recording.durationMs?.let(::formatTimestamp), statusOf(item, job)).joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (recording.error != null && job == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            job?.progress?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth().padding(top = 6.dp)) }
        }
    }
}

internal fun dateOf(ms: Long): String =
    DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

internal fun statusOf(item: LibraryItem, job: Job?): String = when {
    job?.progress != null -> if (job.step == Step.Transcribe) "Transcribing" else "Transcript ready, summarizing"
    job?.step == Step.Transcribe -> "In the queue"
    item.recording.error != null -> "Needs attention"
    item.hasSummary -> "Summary ready"
    item.hasTranscript -> "Transcript ready"
    item.recording.sendToComputer -> "Waiting for your computer"
    item.recording.durationMs == null -> "Receiving"
    else -> "Not transcribed"
}
