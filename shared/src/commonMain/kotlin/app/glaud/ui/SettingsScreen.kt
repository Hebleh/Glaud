package app.glaud.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.glaud.ai.ModelCatalog
import app.glaud.ai.ModelPackage
import app.glaud.ai.ModelState
import app.glaud.ai.readyLanguageModel
import app.glaud.store.ChatApp
import app.glaud.store.Settings

@Composable
fun SettingsScreen(model: AppModel) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    val library = model.glaud.library
    val settings by library.settings.collectAsState()
    val change = { f: (Settings) -> Settings -> library.updateSettings(f) }

    if (model.platform.isPhone) {
        PhoneLinkSection(model, settings, change)
        if (!model.platform.backgroundUseAllowed) {
            Section("Background recording")
            Hint("OnePlus phones stop background apps to save battery, which could cut a recording short.")
            OutlinedButton(onClick = model.platform::allowBackgroundUse) { Text("Let Glaud run in the background") }
        }
        Section("Safety copy")
        Toggle("Keep a copy in the phone's Recordings folder", settings.keepSecondCopy) { on -> change { it.copy(keepSecondCopy = on) } }
        Hint("Survives uninstalling Glaud. Other apps you allow to read audio can see it.")
    }

    Section("Transcripts", divider = model.platform.isPhone)
    ModelRow(model, ModelCatalog.speech)
    Toggle("Transcribe new recordings automatically", settings.transcribeAutomatically) { on -> change { it.copy(transcribeAutomatically = on) } }
    Toggle("Label who is speaking", settings.labelSpeakers) { on -> change { it.copy(labelSpeakers = on) } }

    Section("Summaries")
    val states by model.glaud.models.states.collectAsState()
    val inUse = remember(states, settings.summaryModel) { readyLanguageModel(library, model.glaud.models) }
    for (choice in ModelCatalog.languageModels) ModelRow(model, choice, selected = choice == inUse) { change { it.copy(summaryModel = choice.id) } }
    Toggle("Summarize automatically after transcribing", settings.summarizeAutomatically) { on -> change { it.copy(summarizeAutomatically = on) } }
    Text("Chat app for exports")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (app in ChatApp.entries) FilterChip(settings.chatApp == app, onClick = { change { it.copy(chatApp = app) } }, label = { Text(app.label) })
    }

    if (!model.platform.isPhone) {
        ComputerLinkSection(model, settings, change)
    }

    VoicesSection(model)
}

@Composable
private fun Section(title: String, divider: Boolean = true) {
    if (divider) HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text(title, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f).padding(end = 12.dp))
    Switch(on, onChange)
}

@Composable
private fun ModelRow(model: AppModel, choice: ModelPackage, selected: Boolean = false, onSelect: (() -> Unit)? = null) {
    val states by model.glaud.models.states.collectAsState()
    val state = states[choice.id] ?: ModelState.Missing
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("${choice.name}, ${sizeOf(choice.bytes)}")
                Hint(choice.description)
            }
            when (state) {
                ModelState.Missing, is ModelState.Failed -> OutlinedButton(onClick = { model.download(choice) }) { Text("Download") }
                is ModelState.Downloading -> TextButton(onClick = { model.stopDownload(choice) }) { Text("Pause") }
                ModelState.Ready -> {
                    if (onSelect != null) FilterChip(selected, onSelect, label = { Text(if (selected) "In use" else "Use") })
                    TextButton(onClick = { model.glaud.models.delete(choice) }) { Text("Remove") }
                }
            }
        }
        if (state is ModelState.Downloading) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth())
        if (state is ModelState.Failed) Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

private fun sizeOf(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${bytes / 1_000_000} MB"

@Composable
private fun PhoneLinkSection(model: AppModel, settings: Settings, change: ((Settings) -> Settings) -> Unit) {
    var pasting by remember { mutableStateOf(false) }
    Text("Your computer", style = MaterialTheme.typography.titleMedium)
    val computer = settings.computer
    if (computer == null) {
        Hint("Pair a Mac or PC and it does the transcribing and summarizing, which saves phone battery. On the computer, open Glaud, then Settings, then Phone.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = model.platform::scanPairingCode) { Text("Scan pairing code") }
            TextButton(onClick = { pasting = true }) { Text("Type it in") }
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("New recordings go to ${computer.name}", Modifier.weight(1f))
            TextButton(onClick = { change { it.copy(computer = null) } }) { Text("Unpair") }
        }
        Toggle("Also send over mobile data", settings.useMobileData) { on -> change { it.copy(useMobileData = on) } }
        Hint("Recordings wait safely on this phone until the computer can be reached. Install Tailscale on both devices to reach it from school Wi-Fi or anywhere else.")
    }
    if (pasting) TextDialog("Pair a computer", "", "Pairing code", onDismiss = { pasting = false }, onSave = model::pair)
}

@Composable
private fun ComputerLinkSection(model: AppModel, settings: Settings, change: ((Settings) -> Settings) -> Unit) {
    Section("Phone")
    Toggle("Receive recordings from my phone", settings.receiveFromPhone) { on -> change { it.copy(receiveFromPhone = on) } }
    val pairing = if (settings.receiveFromPhone) model.platform.pairing() else null
    if (pairing == null) {
        Hint("Your phone sends its recordings here to be transcribed and summarized. Only a paired phone can connect, and the connection is encrypted.")
        return
    }
    var show by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { show = !show }) { Text(if (show) "Hide pairing code" else "Show pairing code") }
    if (show) {
        val link = remember(pairing) { pairing.toLink() }
        QrCode(remember(link) { model.platform.qrCode(link) })
        Hint("On your phone, open Glaud, then Settings, then Scan pairing code. Anyone with this code can send recordings here, so keep it private.")
        SelectionContainer { Text(link, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun QrCode(rows: List<BooleanArray>) {
    if (rows.isEmpty()) return
    // Always dark on white, because many scanners cannot read inverted codes.
    Canvas(Modifier.background(Color.White).padding(16.dp).size(240.dp)) {
        val cell = size.width / rows.size
        rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, dark -> if (dark) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f)) }
        }
    }
}

@Composable
private fun VoicesSection(model: AppModel) {
    val voices by model.glaud.library.voices.collectAsState()
    Section("Known voices")
    if (voices.isEmpty()) Hint("Tap a speaker's name in a transcript to tell Glaud who it is. It will recognize them from then on.")
    for (voice in voices) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(voice.name, Modifier.weight(1f))
            TextButton(onClick = { model.glaud.library.forgetVoice(voice.name) }) { Text("Forget") }
        }
    }
}
