package app.glaud.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.glaud.data.formatTimestamp

@Composable
fun AskScreen(model: AppModel) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    val settings by model.glaud.library.settings.collectAsStateWithLifecycle()
    val localModel = model.glaud.localModels?.ready?.collectAsStateWithLifecycle()?.value == true
    Text("Ask your recordings", style = MaterialTheme.typography.headlineSmall)
    OutlinedTextField(
        model.question, { model.question = it }, Modifier.fillMaxWidth(),
        placeholder = { Text("When is the lab report due?") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { if (localModel) model.ask() else model.askInChat() }), singleLine = true,
    )
    val ready = model.question.isNotBlank() && model.partialAnswer == null
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (localModel) Button(onClick = model::ask, enabled = ready) { Text("Ask on this device") }
        OutlinedButton(onClick = model::askInChat, enabled = ready) { Text("Ask in ${settings.chatApp.label}") }
    }
    model.partialAnswer?.let {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(it.ifEmpty { "Reading your transcripts" }, style = MaterialTheme.typography.bodyLarge)
    }
    model.answer?.let { answer ->
        Markdown(answer.text)
        if (answer.sources.isNotEmpty()) Text("Sources", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        answer.sources.forEachIndexed { index, source ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                    model.open(source.recording.id)
                    model.glaud.player.play(source.recording.id, model.glaud.library.audioFile(source.recording.id), source.startMs)
                }.padding(8.dp),
            ) {
                Text("[${index + 1}] ${source.recording.title}, ${formatTimestamp(source.startMs)}", color = MaterialTheme.colorScheme.primary)
                Text(source.text.take(160).replace('\n', ' ') + "…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
