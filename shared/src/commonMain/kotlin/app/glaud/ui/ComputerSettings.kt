package app.glaud.ui

import app.glaud.data.Pairing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import app.glaud.store.Settings

/** On the stronger computer: takes in recordings from other devices. */
@Composable
internal fun ReceivingSection(model: AppModel, settings: Settings, change: ((Settings) -> Settings) -> Unit) {
    Section("Work for my other devices")
    Toggle("Transcribe and summarize recordings from my other devices", settings.receiveFromPhone) { on -> change { it.copy(receiveFromPhone = on) } }
    val pairing = model.platform.pairing()
    if (pairing == null) {
        Hint("Your phone or laptop sends its recordings here. Only paired devices can connect, and the connection is encrypted.")
        return
    }
    var show by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { show = !show }) { Text(if (show) "Hide pairing code" else "Show pairing code") }
    if (show) {
        val link = remember(pairing) { pairing.toLink() }
        QrCode(remember(link) { model.platform.qrCode(link) })
        Hint("On your phone, open Glaud, then Settings, then Scan pairing code. Anyone with this code can send recordings here, so keep it private.")
        Hint("If this computer asks whether Glaud may receive connections, allow it, on public networks too. Otherwise nothing arrives.")
        TextButton(onClick = { model.platform.copy(link) }) { Text("Copy the code for another computer") }
    }
    RelayRow(model, settings, change)
}

@Composable
private fun RelayRow(model: AppModel, settings: Settings, change: ((Settings) -> Settings) -> Unit) {
    var entering by remember { mutableStateOf(false) }
    if (settings.relay != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("The relay is on, so your devices can send from any network", Modifier.weight(1f).padding(end = 12.dp))
            TextButton(onClick = { change { it.copy(relay = null) } }) { Text("Turn off") }
        }
        model.platform.relayProblem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        return
    }
    Hint("Devices on another network, such as school Wi-Fi, can send through a relay: a small script in your own Google account that passes on encrypted files. Copy the script, paste it into the page that opens, deploy it as a web app for anyone, then enter its address here.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = model.platform::copyRelayScript) { Text("Copy the relay script") }
        TextButton(onClick = { entering = true }) { Text("Enter its address") }
    }
    if (entering) TextDialog("Turn on the relay", "", "Web app address", onDismiss = { entering = false }, note = "It ends in /exec.", onSave = model.platform::useRelay)
}

/** On the phone or a weaker computer: hands recordings to the paired one. */
@Composable
internal fun SendingSection(model: AppModel, settings: Settings, change: ((Settings) -> Settings) -> Unit, divider: Boolean = true) {
    val isPhone = model.platform.isPhone
    var pasting by remember { mutableStateOf(false) }
    Section(if (isPhone) "Your computer" else "Let another computer do the work", divider)
    val computer = settings.computer
    if (computer == null) {
        val saving = if (isPhone) ", which saves phone battery" else ""
        Hint("Pair a stronger computer and it does the transcribing and summarizing$saving. There, open Glaud, then Settings, and turn on work for other devices.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isPhone) OutlinedButton(onClick = model.platform::scanPairingCode) { Text("Scan pairing code") }
            TextButton(onClick = { pasting = true }) { Text("Enter pairing code") }
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("New recordings go to ${computer.name}", Modifier.weight(1f))
            TextButton(onClick = { change { it.copy(computer = null) } }) { Text("Unpair") }
        }
        if (isPhone) Toggle("Also send over mobile data", settings.useMobileData) { on -> change { it.copy(useMobileData = on) } }
        Hint(
            if (computer.relay != null) "Sent directly when both are on the same network, and through your relay otherwise. Everything stays on this device too."
            else "Everything stays on this device too, and is sent once the computer can be reached. To reach it from other networks, turn on the relay there.",
        )
    }
    if (pasting) TextDialog("Pair a computer", "", "Pairing code", onDismiss = { pasting = false }, onSave = model::pair)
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
