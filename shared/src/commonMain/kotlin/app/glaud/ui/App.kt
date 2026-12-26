package app.glaud.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab as TabButton
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.glaud.data.Recording

@Composable
fun App(model: AppModel) = GlaudTheme {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model.message) {
        model.message?.let {
            snackbar.showSnackbar(it, duration = if (it.length > 70) SnackbarDuration.Long else SnackbarDuration.Short)
            model.message = null
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val wide = maxWidth >= 840.dp
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = { if (!wide && model.openRecording == null) BottomBar(model) },
        ) { padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) { // for the keyboard of a phone
                if (wide) WideLayout(model) else NarrowLayout(model)
            }
        }
    }
    model.naming?.let { waiting ->
        val recording = model.glaud.library.get(waiting.id)
        if (recording != null) NameDialog(model, recording, onDismiss = { model.naming = null }, onSkip = waiting.action, onNamed = waiting.action)
    }
}

@Composable
private fun BottomBar(model: AppModel) = NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
    for (tab in Tab.entries) {
        NavigationBarItem(
            selected = model.tab == tab,
            onClick = { model.tab = tab },
            icon = { Icon(iconOf(tab), contentDescription = null) },
            label = { Text(tab.label) },
        )
    }
}

private fun iconOf(tab: Tab) = when (tab) {
    Tab.Recordings -> Icons.List
    Tab.Ask -> Icons.Chat
    Tab.Settings -> Icons.Tune
}

@Composable
private fun NarrowLayout(model: AppModel) {
    val open = model.openRecording
    val lists = rememberSaveableStateHolder() // they stay where they are while something else is shown
    when {
        model.tab == Tab.Ask -> AskScreen(model)
        model.tab == Tab.Settings -> SettingsScreen(model)
        open != null -> RecordingScreen(model, open, onBack = { model.back() })
        else -> lists.SaveableStateProvider("lists") { RecordingsScreen(model) }
    }
}

@Composable
private fun WideLayout(model: AppModel) = Row(Modifier.fillMaxSize()) {
    Box(Modifier.width(380.dp).fillMaxHeight()) { RecordingsScreen(model) }
    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(Modifier.weight(1f).fillMaxHeight()) {
        PrimaryTabRow(model.tab.ordinal, containerColor = MaterialTheme.colorScheme.background) {
            for (tab in Tab.entries) {
                TabButton(model.tab == tab, onClick = { model.tab = tab }, text = { Text(if (tab == Tab.Recordings) "Recording" else tab.label) })
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 820.dp).fillMaxSize()) {
                val open = model.openRecording
                when {
                    model.tab == Tab.Ask -> AskScreen(model)
                    model.tab == Tab.Settings -> SettingsScreen(model)
                    open != null -> RecordingScreen(model, open, onBack = null)
                    else -> EmptyHint("Choose a recording to see its summary and transcript.")
                }
            }
        }
    }
}

@Composable
internal fun EmptyHint(text: String) = Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
