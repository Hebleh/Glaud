package app.glaud.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.glaud.data.Folder
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.defaultTitle

/** The name of a recording. A tap changes it, and while it has none, the folders are one tap away. */
@Composable
internal fun Name(model: AppModel, recording: Recording, style: TextStyle, modifier: Modifier = Modifier) = Column(modifier) {
    var changing by remember(recording.id) { mutableStateOf(false) }
    Row(Modifier.clickable(onClickLabel = "Change the name") { changing = true }, verticalAlignment = Alignment.CenterVertically) {
        Text(recording.title, Modifier.weight(1f, fill = false), style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Edit, contentDescription = null, Modifier.padding(start = 8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (recording.isUnnamed) FolderChips(model, recording, chosen = null, most = 4) { model.change { model.glaud.move(recording.id, it) } }
    if (changing) NameDialog(model, recording, onDismiss = { changing = false })
}

/** [onSkip] goes on without a name, for when something is waiting for it. [onNamed] goes on with it. */
@Composable
internal fun NameDialog(model: AppModel, recording: Recording, onDismiss: () -> Unit, onSkip: (() -> Unit)? = null, onNamed: () -> Unit = {}) {
    fun nameOf(recording: Recording) = (if (recording.isUnnamed) "" else recording.title).let { TextFieldValue(it, TextRange(it.length)) }
    var name by remember { mutableStateOf(nameOf(recording)) }
    var folder by remember { mutableStateOf(recording.folder) }
    val field = remember { FocusRequester() }
    fun save() {
        if (name.text.isBlank()) return
        onDismiss()
        model.change { model.glaud.rename(recording.id, name.text, folder) }
        onNamed()
    }
    /** What someone typed stays. A name that came from a folder goes with it. */
    fun choose(new: Folder?) {
        val now = recording.copy(folder = folder, title = name.text.ifBlank { defaultTitle(recording.kind, recording.createdAt) })
        name = nameOf(now.into(new))
        folder = new
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (recording.kind) {
                    RecordingKind.Class -> "Which class is this?"
                    RecordingKind.Meeting -> "Which meeting is this?"
                    RecordingKind.Note -> "What is this about?"
                },
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FolderChips(model, recording, folder, onChoose = ::choose)
                OutlinedTextField(
                    name, { name = it }, Modifier.focusRequester(field), label = { Text("Name") }, singleLine = true,
                    supportingText = { Text("Files you share or export are called like this, with the date.") },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { save() },
                )
            }
            LaunchedEffect(Unit) { field.requestFocus() }
        },
        confirmButton = { TextButton(onClick = ::save, enabled = name.text.isNotBlank()) { Text("Save") } },
        dismissButton = { if (onSkip != null) TextButton(onClick = { onDismiss(); onSkip() }) { Text("Skip") } else TextButton(onDismiss) { Text("Cancel") } },
    )
}
