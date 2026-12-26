package app.glaud.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.glaud.calendar.Appointment
import app.glaud.calendar.CalendarEvent
import app.glaud.calendar.meetingTitle
import app.glaud.calendar.whenText
import app.glaud.data.Recording

/** Asks about a meeting that people arranged in a recording. Only one that they agreed on stands out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MeetingCard(model: AppModel, recording: Recording, meeting: Appointment, onPlay: (Long) -> Unit) {
    var adding by remember(meeting) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = if (meeting.agreed) colors.primaryContainer else colors.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(meeting.whenText?.let { if (meeting.agreed) "Meeting on $it" else "Meeting on $it?" } ?: "Another meeting?", style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    meeting.agreed -> "It sounds like you agreed on this. Put it in your calendar?"
                    meeting.day != null -> "This came up, but it does not sound settled."
                    else -> "You talked about one, but did not settle on a date."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (meeting.agreed) Button(onClick = { adding = true }) { Text("Add to calendar") } else OutlinedButton(onClick = { adding = true }) { Text("Add to calendar") }
                TextButton(onClick = { onPlay(meeting.atMs) }) { Text("Listen") }
                TextButton(onClick = { model.change { model.glaud.answerMeeting(recording.id, meeting) } }) { Text(if (meeting.agreed) "No" else "Dismiss") }
            }
        }
    }
    if (adding) EventDialog(model, recording, meeting, onDismiss = { adding = false })
}

/** The class and the number of the group are filled in. What the meeting is about, only the user knows. */
@Composable
private fun EventDialog(model: AppModel, recording: Recording, meeting: Appointment, onDismiss: () -> Unit) {
    var group by remember { mutableStateOf(recording.folder?.group.orEmpty()) }
    var notes by remember { mutableStateOf("") }
    val folder = recording.folder?.copy(group = group.trim())
    val title = folder?.meetingTitle() ?: recording.title
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(meeting.whenText ?: "No day yet. Your calendar starts with today, so change it there.")
                if (recording.folder?.group?.isBlank() == true) OutlinedTextField(group, { group = it }, label = { Text("Number of your group") }, singleLine = true)
                OutlinedTextField(
                    notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("Agenda and notes") }, minLines = 3,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                )
                Hint("Your calendar opens with this filled in. It is only added once you save it there.")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                model.change {
                    if (folder != null && folder.group != recording.folder?.group) model.glaud.saveFolder(folder)
                    model.platform.openCalendar(CalendarEvent(title, meeting.day, meeting.time, notes.trim()))
                    model.glaud.answerMeeting(recording.id, meeting)
                }
            }) { Text("Open calendar") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
