package app.glaud.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.glaud.data.Folder
import app.glaud.data.Recording
import app.glaud.data.readTerms
import app.glaud.store.suggestFolders
import app.glaud.work.Job

/** A folder in the list, and how far the work on its [recordings] is. */
@Composable
internal fun FolderRow(folder: Folder, recordings: List<Recording>, jobs: List<Job>, onClick: () -> Unit) = Surface(
    Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
    shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Row(Modifier.padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(Icons.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(folder.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(countOf(recordings), recordings.maxOfOrNull { it.createdAtMs }?.let(::dateOf)).joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val working = jobs.find { job -> job.progress != null && recordings.any { it.id == job.recordingId } }
            working?.progress?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth().padding(top = 6.dp)) }
        }
    }
}

private fun countOf(recordings: List<Recording>) = when (recordings.size) {
    0 -> "No recordings yet"
    1 -> "1 recording"
    else -> "${recordings.size} recordings"
}

/** The way back to all folders, and what this one is called. */
@Composable
internal fun FolderTitle(model: AppModel, folder: Folder, recordings: List<Recording>) = Row(verticalAlignment = Alignment.CenterVertically) {
    var changing by remember { mutableStateOf(false) }
    IconButton(onClick = { model.openFolder = null }) { Icon(Icons.Back, "All folders") }
    Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Change this folder") { changing = true }.padding(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(folder.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Edit, "Change this folder", Modifier.padding(start = 8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val terms = folder.terms.size.takeIf { it > 0 }?.let { if (it == 1) "1 term" else "$it terms" }
        Hint(listOfNotNull(folder.group.ifEmpty { null }?.let { "Group $it" }, countOf(recordings), terms).joinToString("  ·  "))
    }
    if (changing) FolderDialog(model, folder, onDismiss = { changing = false })
}

/** Puts a recording into a folder with one tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FolderChips(model: AppModel, recording: Recording, chosen: Folder?, most: Int = Int.MAX_VALUE, onChoose: (Folder?) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val folders by model.glaud.library.folders.all.collectAsState()
        var adding by remember { mutableStateOf(false) }
        val suggested = remember(recording.id, folders) { suggestFolders(recording, folders, model.glaud.library.items.value.map { it.recording }) }
        for (folder in suggested.take(most)) {
            val selected = folder.name == chosen?.name
            FilterChip(selected, onClick = { onChoose(folder.takeIf { !selected }) }, label = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
        AssistChip(onClick = { adding = true }, label = { Text("New folder") }, leadingIcon = { Icon(Icons.Add, contentDescription = null, Modifier.size(18.dp)) })
        if (adding) FolderDialog(model, null, onDismiss = { adding = false }, onSaved = onChoose)
    }

/** Makes a new folder, or changes [folder]. */
@Composable
internal fun FolderDialog(model: AppModel, folder: Folder?, onDismiss: () -> Unit, onSaved: (Folder) -> Unit = {}) {
    var name by remember { mutableStateOf(folder?.name.orEmpty()) }
    var group by remember { mutableStateOf(folder?.group.orEmpty()) }
    var terms by remember { mutableStateOf(folder?.terms.orEmpty().joinToString()) }
    var deleting by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val taken = model.glaud.library.folders.find(name).let { it != null && it.name != folder?.name }
    val ready = name.isNotBlank() && !taken
    fun save() {
        if (!ready) return
        onDismiss()
        model.change {
            model.glaud.saveFolder((folder ?: Folder(name)).copy(name = name, group = group.trim(), terms = readTerms(terms)), instead = folder?.name ?: name)
            model.glaud.library.folders.find(name)?.let(onSaved)
        }
        if (folder != null && folder.name == model.openFolder) model.openFolder = name.trim()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (folder == null) "New folder" else "Change this folder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    name, { name = it }, Modifier.focusRequester(field), label = { Text("Name") }, placeholder = { Text("Biology 101") }, singleLine = true, isError = taken,
                    supportingText = { Text(if (taken) "There is already a folder with this name." else "Recordings in it are called like this.") },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { save() },
                )
                if (folder != null) {
                    OutlinedTextField(group, { group = it }, label = { Text("Your group") }, placeholder = { Text("3") }, singleLine = true)
                    OutlinedTextField(
                        terms, { terms = it }, label = { Text("Names and terms") }, placeholder = { Text("Siobhan Nguyen, exergonic") }, maxLines = 4,
                        supportingText = { Text("Words that come up here. Separate them with commas. Glaud listens for them.") },
                    )
                    TextButton(onClick = { deleting = true }) { Text("Delete this folder", color = MaterialTheme.colorScheme.error) }
                }
            }
            LaunchedEffect(Unit) { if (folder == null) field.requestFocus() }
        },
        confirmButton = { TextButton(onClick = ::save, enabled = ready) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
    if (deleting && folder != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete the folder ${folder.name}?") },
        text = { Text("Its recordings stay. Who speaks there, and its names and terms, are gone.") },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                model.openFolder = null
                model.change { model.glaud.library.folders.delete(folder.name) }
            }) { Text("Delete the folder", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Keep") } },
    )
}
