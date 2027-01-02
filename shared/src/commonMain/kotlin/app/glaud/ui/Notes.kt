package app.glaud.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.glaud.data.Mark
import app.glaud.data.Recording
import app.glaud.data.formatTimestamp

/** For what the listener wants to add. What is written here belongs to [atMs], the moment when they begin. */
@Composable
internal fun NoteField(model: AppModel, id: String, atMs: Long) {
    val draft = model.draft?.takeIf { it.id == id }
    OutlinedTextField(
        draft?.text.orEmpty(), { model.write(id, atMs, it) },
        Modifier.fillMaxWidth().onPreviewKeyEvent { key ->
            val done = draft != null && key.key == Key.Enter && !key.isShiftPressed
            if (done && key.type == KeyEventType.KeyDown) model.saveNote()
            done
        },
        placeholder = { Text("Write a note for the summary") }, maxLines = 5,
        supportingText = draft?.let { { Text("Belongs to ${formatTimestamp(it.atMs)}") } },
        trailingIcon = draft?.let { { TextButton(onClick = model::saveNote) { Text("Save") } } },
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { model.saveNote() },
    )
}

/** One of the user's own notes, where it belongs. */
@Composable
internal fun NoteRow(note: Mark, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Change this note", onClick = onClick).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(formatTimestamp(note.atMs), Modifier.width(64.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(note.note, Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
    }
}

/** Changes a [note], or adds one where something is missing. That one has no text yet. */
@Composable
internal fun NoteDialog(model: AppModel, recording: Recording, note: Mark, onDismiss: () -> Unit) {
    val old = note.takeIf { it.note.isNotBlank() }
    val title = if (old == null) "What was missed at ${formatTimestamp(note.atMs)}?" else "Your note at ${formatTimestamp(note.atMs)}"
    TextDialog(title, note.note, "Note", onDismiss, note = old?.let { "Without any text, it is removed." }, singleLine = false) { text ->
        model.change { model.glaud.writeNote(recording.id, note.atMs, text, instead = old) }
    }
}
