package app.glaud.local

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.glaud.store.Library
import app.glaud.ui.Hint
import app.glaud.ui.ModelRow
import app.glaud.ui.Section
import app.glaud.ui.TextDialog
import app.glaud.ui.Toggle

/** What this module adds to the settings screen. */
@Composable
internal fun LocalModelSettings(models: OnDeviceModels, library: Library, isPhone: Boolean, onMessage: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val settings by library.settings.collectAsStateWithLifecycle()
    Section("Summaries on this device")
    val download by produceState(models.begun(), models) { if (value == null) value = models.best() }
    download?.let { ModelRow(it) } ?: Hint("Choosing a model for this device")
    if (!isPhone) Toggle("Summarize automatically after transcribing", settings.summarizeAutomatically) { on ->
        library.updateSettings { it.copy(summarizeAutomatically = on) }
    }
    if (!isPhone) Hint("Keeps this computer busy for some minutes after every recording, also after those from your other devices. Without it, a summary is one tap away.")
    if (!isPhone) OwnServerSection(models, onMessage)
}

/** The user's own bigger models. */
@Composable
private fun OwnServerSection(models: OnDeviceModels, onMessage: (String) -> Unit) {
    Section("Your own models")
    Hint("Bigger models can write the summaries instead, through LM Studio, Ollama or any other server with an OpenAI-compatible API. While it cannot be reached, Glaud uses its own model.")
    var entering by remember { mutableStateOf(false) }
    var editingContext by remember { mutableStateOf(false) }
    val find = { address: String?, key: String -> models.findServers(address, key, onMessage) }
    val choices = models.offered
    val server = models.server.collectAsStateWithLifecycle().value
    if (choices != null) {
        for (choice in choices) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(choice.model)
                Hint(choice.address)
            }
            OutlinedButton(onClick = { models.use(choice) }) { Text("Use") }
        }
        TextButton(onClick = { models.offered = null }) { Text("Cancel") }
    } else if (server != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("${server.model} writes the summaries")
                Hint("At ${server.address}, reading up to ${server.contextTokens} tokens at once")
            }
            TextButton(onClick = { models.use(null) }) { Text("Stop using it") }
        }
        TextButton(onClick = { editingContext = true }) { Text("Change how much it reads") }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { find(null, "") }) { Text("Find on this computer") }
            TextButton(onClick = { entering = true }) { Text("Enter an address") }
        }
    }
    if (entering) ServerDialog(onDismiss = { entering = false }, onSave = find)
    if (editingContext && server != null) {
        TextDialog(
            "Context length", "${server.contextTokens}", "Tokens", onDismiss = { editingContext = false },
            note = "Use what the server gives the model. One hour of class is about 13,000 tokens. Longer recordings are read in parts.",
        ) { text ->
            val tokens = text.trim().toIntOrNull()
            if (tokens != null && tokens >= 4_096) models.use(server.copy(contextTokens = tokens)) else onMessage("Enter a number from 4096 up")
        }
    }
}

@Composable
private fun ServerDialog(onDismiss: () -> Unit, onSave: (address: String, key: String) -> Unit) {
    var address by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Model server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(address, { address = it }, label = { Text("Address, such as 192.168.1.5:1234") }, singleLine = true)
                OutlinedTextField(key, { key = it }, label = { Text("Key, if it needs one") }, singleLine = true)
                Hint("Your transcripts are sent to this address to be summarized.")
            }
        },
        confirmButton = { TextButton(onClick = { onSave(address, key); onDismiss() }) { Text("Show its models") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
