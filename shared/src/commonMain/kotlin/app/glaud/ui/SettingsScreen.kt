package app.glaud.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
        Section("Safety copy")
        Toggle("Keep copies in the phone's Recordings folder and gallery", settings.keepSecondCopy) { on -> change { it.copy(keepSecondCopy = on) } }
        Hint("The recordings, and photos taken in Glaud. Survives uninstalling it. Other apps you allow to read audio or photos can see them.")
    }

    Section("Transcripts", divider = model.platform.isPhone)
    ModelRow(model.glaud.speechModel)
    Toggle("Transcribe new recordings automatically", settings.transcribeAutomatically) { on -> change { it.copy(transcribeAutomatically = on) } }
    Toggle("Label who is speaking", settings.labelSpeakers) { on -> change { it.copy(labelSpeakers = on) } }
    Hint("On battery, only the text is written right after a recording. Speakers and summaries are added while the ${if (model.platform.isPhone) "phone" else "computer"} charges.")

    Section("Chat app")
    Hint("Gets your transcripts when you ask it for a summary or an answer.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (app in ChatApp.entries) FilterChip(settings.chatApp == app, onClick = { change { it.copy(chatApp = app) } }, label = { Text(app.label) })
    }

    model.glaud.localModels?.Settings(model)

    if (!model.platform.isPhone) {
        ReceivingSection(model, settings, change)
        SendingSection(model, settings, change)
    }

    VoicesSection(model)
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
