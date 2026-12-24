package app.glaud.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.glaud.ai.ModelCatalog
import app.glaud.ai.ModelPackage
import app.glaud.ai.ModelState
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
        SendingSection(model, settings, change, divider = false)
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
    ModelRow(model, model.glaud.device.localModel.files)
    Toggle("Summarize automatically after transcribing", settings.summarizeAutomatically) { on -> change { it.copy(summarizeAutomatically = on) } }
    Text("Chat app for exports")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (app in ChatApp.entries) FilterChip(settings.chatApp == app, onClick = { change { it.copy(chatApp = app) } }, label = { Text(app.label) })
    }

    if (!model.platform.isPhone) {
        OwnServerSection(model, settings)
        ReceivingSection(model, settings, change)
        SendingSection(model, settings, change)
    }

    VoicesSection(model)
}

@Composable
internal fun Section(title: String, divider: Boolean = true) {
    if (divider) HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text(title, style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f).padding(end = 12.dp))
    Switch(on, onChange)
}

@Composable
private fun ModelRow(model: AppModel, choice: ModelPackage) {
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
                ModelState.Ready -> TextButton(onClick = { model.glaud.models.delete(choice) }) { Text("Remove") }
            }
        }
        if (state is ModelState.Downloading) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth())
        if (state is ModelState.Failed) Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

private fun sizeOf(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${bytes / 1_000_000} MB"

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
