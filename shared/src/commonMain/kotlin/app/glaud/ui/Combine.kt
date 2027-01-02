package app.glaud.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.glaud.data.Combination
import app.glaud.data.Gap
import app.glaud.data.Recording
import app.glaud.data.apartFrom
import app.glaud.data.combinationOf
import app.glaud.data.formatTimestamp
import app.glaud.data.isTimeKnown
import app.glaud.prompt.missingFrom
import app.glaud.store.Library

/** For when a recording was cut short and another device went on. Makes one of the two, and asks what was missed in between. */
@Composable
internal fun CombineDialog(model: AppModel, recording: Recording, others: List<Recording>, onDismiss: () -> Unit) {
    var other by remember { mutableStateOf<Recording?>(null) }
    var otherFirst by remember { mutableStateOf(false) }
    var missed by remember { mutableStateOf("") }
    val result = remember(recording, other, otherFirst) { other?.let { combinationOf(recording, it, otherFirst) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (other == null) "Combine with which one?" else "Combine with this one?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val chosen = other
                if (chosen == null || result == null) {
                    for (one in others.sortedBy { it.apartFrom(recording) }.take(MOST_SHOWN)) OtherRow(recording, one) { other = one }
                    OnAnotherDevice(model, recording)
                } else {
                    OtherRow(recording, chosen)
                    if (!recording.isTimeKnown || !chosen.isTimeKnown) {
                        Text("Nothing says when one of them was made. Where does the other one belong?")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!otherFirst, onClick = { otherFirst = false }, label = { Text("After this one") })
                            FilterChip(otherFirst, onClick = { otherFirst = true }, label = { Text("Before it") })
                        }
                    }
                    Text(whatIsMissing(result))
                    if (result.gaps.isNotEmpty()) OutlinedTextField(missed, { missed = it }, label = { Text("What was missed? (optional)") }, maxLines = 5)
                    if (result.addsSomething) Hint("You get one recording with one transcript. The two that it is made of stay under Recently deleted for ${Library.KEEP_DELETED_DAYS} days.")
                }
            }
        },
        confirmButton = {
            val chosen = other
            if (chosen != null && result?.addsSomething == true) TextButton(onClick = { model.combine(recording, chosen, otherFirst, missed); onDismiss() }) { Text("Combine") }
        },
        dismissButton = { if (other == null) TextButton(onDismiss) { Text("Cancel") } else TextButton(onClick = { other = null }) { Text("Back") } },
    )
}

private const val MOST_SHOWN = 12

private fun whatIsMissing(result: Combination): String {
    val only = result.gaps.singleOrNull()
    return when {
        !result.addsSomething -> "Everything in it was recorded here too, so there is nothing to add."
        only?.lostMs == Gap.UNKNOWN -> "Nobody knows how much is missing between them."
        only != null -> "${formatTimestamp(only.lostMs)} between them was not recorded."
        result.gaps.isNotEmpty() -> "Neither of them has ${missingFrom(result.recording.copy(gaps = result.gaps))}."
        else -> "Nothing is missing between them. Where both were recording, the one you have open counts."
    }
}

@Composable
private fun OtherRow(recording: Recording, other: Recording, onClick: (() -> Unit)? = null) = Surface(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = onClick != null) { onClick?.invoke() },
    color = MaterialTheme.colorScheme.surface,
) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(other.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val apart = other.apartFrom(recording)
        val distance = when {
            apart > SAME_DAY_MS -> null
            apart == 0L -> "at the same time"
            else -> formatTimestamp(apart) + if (other.createdAtMs > recording.createdAtMs) " after this one" else " before this one"
        }
        val date = (if (other.isTimeKnown) "" else "Imported ") + dateOf(other.createdAtMs)
        Text(
            listOfNotNull(date, other.durationMs?.let { "${formatTimestamp(it)} long" }, distance).joinToString("  ·  "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val SAME_DAY_MS = 12 * 3_600_000L

/** How the two get onto one device. */
@Composable
private fun OnAnotherDevice(model: AppModel, recording: Recording) {
    if (!model.platform.isPhone) return Hint("The recordings of a paired phone or tablet arrive here by themselves. Any other one comes in with Import audio.")
    Hint("Is the other one on another device? If both are paired with your computer, combine them there. Or send one of them over, and open it there with Import audio.")
    OutlinedButton(onClick = { model.platform.sendRecording(recording.id, model.glaud.library.audioFile(recording.id)) }) { Text("Send this one") }
}
