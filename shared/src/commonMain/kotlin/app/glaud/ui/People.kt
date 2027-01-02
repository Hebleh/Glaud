package app.glaud.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.glaud.data.Folder
import app.glaud.data.ME
import app.glaud.data.Person
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Role
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import app.glaud.data.formatTimestamp
import app.glaud.recording.LiveRecording

private val Myself = Person(ME)

/** Who speaks in the recordings of a folder. Nobody has to fill this in, but everybody should see that they can. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PeopleCard(model: AppModel, folder: Folder) = Surface(
    Modifier.fillMaxWidth().padding(bottom = 12.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer,
) {
    val voices by model.glaud.library.voices.all.collectAsStateWithLifecycle()
    var changing by remember { mutableStateOf<Person?>(null) }
    var adding by remember { mutableStateOf<Role?>(null) }
    fun isKnown(person: Person) = voices.any { it.name.equals(person.name, ignoreCase = true) }
    val people = folder.people + Myself
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Who speaks here?", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (person in people) AssistChip(
                onClick = { changing = person },
                label = { Text(if (person.role == Role.Professor) "${person.name}, professor" else person.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                Modifier.semantics { if (isKnown(person)) stateDescription = "Glaud knows this voice" },
                leadingIcon = if (isKnown(person)) { { Icon(Icons.Check, contentDescription = null, Modifier.size(18.dp)) } } else null,
            )
            if (folder.people.none { it.role == Role.Professor }) AddChip("Professor") { adding = Role.Professor }
            AddChip("Group member") { adding = Role.Member }
        }
        when {
            folder.people.isEmpty() -> Hint("Add your professor and your group. Glaud learns their voices and yours, and then writes who said what.")
            !people.all(::isKnown) -> Hint("Glaud knows the voices with a check mark. For the others, tap the name while they talk in a recording, or say who it is in a transcript.")
        }
    }
    adding?.let { role -> PersonDialog(if (role == Role.Professor) "Who teaches this?" else "Who is in your group?", Person("", role), onDismiss = { adding = null }) { model.change { model.glaud.savePerson(folder, it) } } }
    changing?.let { person ->
        val forget = if (isKnown(person)) "Forget this voice" to { model.change { model.glaud.forgetVoice(person.name) } } else null
        if (person == Myself) MyVoiceDialog(forget, onDismiss = { changing = null })
        else PersonDialog(
            "Change this person", person, onDismiss = { changing = null },
            others = listOfNotNull(forget, "Remove from this folder" to { model.change { model.glaud.saveFolder(folder.without(person.name)) } }),
        ) { model.change { model.glaud.savePerson(folder, it, instead = person.name) } }
    }
}

@Composable
private fun AddChip(label: String, onClick: () -> Unit) =
    AssistChip(onClick, label = { Text(label) }, leadingIcon = { Icon(Icons.Add, contentDescription = null, Modifier.size(18.dp)) }, border = outline())

/** The usual one cannot be seen on a colored card. */
@Composable
private fun outline() = BorderStroke(1.dp, LocalContentColor.current.copy(alpha = 0.3f))

@Composable
private fun MyVoiceDialog(forget: Pair<String, () -> Unit>?, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Your own voice") },
    text = { Text(if (forget != null) "Glaud knows it, and calls you $ME in every transcript." else "Tap $ME while you talk in a recording, or say in a transcript which speaker you are. A short voice note is enough.") },
    confirmButton = { TextButton(onDismiss) { Text("OK") } },
    dismissButton = forget?.let { (label, action) -> { TextButton(onClick = { onDismiss(); action() }) { Text(label, color = MaterialTheme.colorScheme.error) } } },
)

/** One tap while someone talks, and the transcript knows who that was. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TalkingChips(model: AppModel, live: LiveRecording, recording: Recording) = Column {
    var adding by remember { mutableStateOf<Long?>(null) } // the moment when someone began to type a name
    val tapped = recording.talking.map { Person(it.name) }
    val people = (recording.folder?.people.orEmpty() + tapped + Myself).distinctBy { it.name }
    Hint("Who is talking? Tap the name, and Glaud learns the voice.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (person in people) {
            val justNow = recording.talking.lastOrNull()?.takeIf { live.elapsedMs - it.atMs < 5_000 }?.name == person.name
            FilterChip(justNow, onClick = { model.change { model.glaud.noteTalking(live.id, model.glaud.recorder.positionMs, person) } }, label = { Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
        AddChip("Someone else") { adding = model.glaud.recorder.positionMs }
    }
    adding?.let { atMs ->
        PersonDialog("Who is talking?", Person("", Role.Member), onDismiss = { adding = null }, asksRole = recording.folder != null) { model.change { model.glaud.noteTalking(live.id, atMs, it) } }
    }
}

/** Asks who the speakers are, one after the other, beginning with the one who talks most. Those who hardly say anything do not matter. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WhoIsWho(model: AppModel, recording: Recording, transcript: Transcript, onPlay: (Long) -> Unit) {
    val voices by model.glaud.library.voices.all.collectAsStateWithLifecycle()
    var skipped by remember(recording.id) { mutableStateOf(emptySet<Int>()) }
    var asking by remember(recording.id) { mutableStateOf(false) }
    val folder = recording.folder
    val matters = transcript.speakers.size > 1 || folder?.people?.isNotEmpty() == true || recording.kind == RecordingKind.Note && voices.none { it.name == ME }
    val times = remember(transcript) { transcript.talkTimes() }
    val speaker = transcript.speakers.filter { it.name == null && it.id !in skipped && (times[it.id] ?: 0) >= minOf(60_000, times.values.sum() / 10) }.maxByOrNull { times.getValue(it.id) }
    if (speaker == null || !matters) return
    fun name(person: Person) = model.change { model.glaud.nameSpeaker(recording.id, speaker.id, person) }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Who is ${speaker.label}?", style = MaterialTheme.typography.titleMedium)
                    Text("Talks for ${formatTimestamp(times.getValue(speaker.id))}", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { onPlay(transcript.segments.filter { it.speaker == speaker.id }.maxBy { it.endMs - it.startMs }.startMs) }) {
                    Icon(Icons.Play, contentDescription = null, Modifier.size(18.dp))
                    Text(" Listen")
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (person in choicesFor(speaker, folder, transcript)) AssistChip(onClick = { name(person) }, label = { Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, border = outline())
                AddChip("Someone else") { asking = true }
                TextButton(onClick = { skipped = skipped + speaker.id }) { Text("Skip") }
            }
        }
    }
    if (asking) SpeakerDialog(model, recording, transcript, speaker, onDismiss = { asking = false })
}

/** Everybody who does not have another voice in this recording already. */
private fun choicesFor(speaker: Speaker, folder: Folder?, transcript: Transcript): List<Person> =
    (folder?.people.orEmpty() + Myself).filter { person -> transcript.speakers.none { it.id != speaker.id && it.name == person.name } }

@Composable
internal fun SpeakerDialog(model: AppModel, recording: Recording, transcript: Transcript, speaker: Speaker, onDismiss: () -> Unit) {
    val folder = recording.folder
    val times = transcript.talkTimes()
    val teaches = recording.kind == RecordingKind.Class && folder?.people?.none { it.role == Role.Professor } == true && times[speaker.id] == times.values.max()
    fun name(person: Person?) = model.change { model.glaud.nameSpeaker(recording.id, speaker.id, person) }
    PersonDialog(
        "Who is ${speaker.label}?", Person("", if (teaches) Role.Professor else Role.Member), onDismiss, asksRole = folder != null,
        choices = choicesFor(speaker, folder, transcript).filter { it.name != speaker.name }, note = "Glaud recognizes this voice in every recording from now on, and in those you have.",
        others = if (speaker.name.isNullOrEmpty()) emptyList() else listOf("This is not ${speaker.name}" to { name(null) }),
    ) { name(it) }
}

/** Asks for a name. The [choices] need only one tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonDialog(
    title: String, person: Person, onDismiss: () -> Unit, asksRole: Boolean = true, choices: List<Person> = emptyList(), note: String? = null,
    others: List<Pair<String, () -> Unit>> = emptyList(), onSave: (Person) -> Unit,
) {
    var name by remember { mutableStateOf(person.name) }
    var role by remember { mutableStateOf(person.role) }
    val field = remember { FocusRequester() }
    fun save(person: Person) {
        if (person.name.isBlank()) return
        onDismiss()
        onSave(person.copy(name = person.name.trim()))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                if (choices.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (choice in choices) AssistChip(onClick = { save(choice) }, label = { Text(choice.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
                OutlinedTextField(
                    name, { name = it }, Modifier.focusRequester(field), label = { Text("Name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { save(Person(name, role)) },
                )
                if (asksRole) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (each in Role.entries) FilterChip(role == each, onClick = { role = each }, label = { Text(each.label) })
                }
                note?.let { Hint(it) }
                for ((label, action) in others) TextButton(onClick = { onDismiss(); action() }) { Text(label, color = MaterialTheme.colorScheme.error) }
            }
            LaunchedEffect(Unit) { if (choices.isEmpty()) field.requestFocus() }
        },
        confirmButton = { TextButton(onClick = { save(Person(name, role)) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
