package app.scriptmanager.ui.terminal

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.scriptmanager.core.util.TimeFormat
import app.scriptmanager.ui.appViewModel
import app.scriptmanager.ui.components.EmptyState
import app.scriptmanager.ui.components.ScreenTitle
import app.scriptmanager.ui.components.StateChip
import kotlinx.coroutines.delay

/** Live and saved output. [initialHistoryId] >= 0 opens that finished run (from the History screen). */
@Composable
fun TerminalScreen(initialHistoryId: Long = -1L, viewModel: TerminalViewModel = appViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(initialHistoryId) {
        if (initialHistoryId >= 0) viewModel.openSaved(initialHistoryId)
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { snackbar.showSnackbar(it) }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) viewModel.export { context.contentResolver.openOutputStream(uri, "wt") }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle("Terminal")
            SessionPicker(state, viewModel)

            if (state.selected == null) {
                EmptyState(
                    title = "No sessions",
                    message = "Start a profile with PLAY and its output appears here. Finished runs can be opened from \"Previous runs\" or the History screen."
                )
            } else {
                state.header?.let { HeaderLine(it) }
                SearchAndFilters(state, viewModel)
                Row(
                    Modifier.padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { viewModel.setAutoScroll(!state.autoScroll) }) {
                        Text(if (state.autoScroll) "Auto-scroll: on" else "Auto-scroll: paused")
                    }
                    TextButton(onClick = {
                        val copy = viewModel.copyText()
                        clipboard.setText(AnnotatedString(copy.text))
                    }) { Text("Copy") }
                    TextButton(onClick = { exportLauncher.launch("script-log.txt") }) { Text("Export") }
                    TextButton(onClick = viewModel::clear) { Text("Clear") }
                }
                state.notice?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                    )
                }
                Text(
                    if (state.loading) "Loading log…" else "${state.lines.size} line(s)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
                InputBar(viewModel::sendInput)
                TerminalView(
                    lines = state.lines,
                    query = state.filter.query,
                    showTimestamps = state.showTimestamps,
                    autoScroll = state.autoScroll,
                    onUserScrolledAway = { viewModel.setAutoScroll(false) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
        SnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun SessionPicker(state: TerminalUiState, viewModel: TerminalViewModel) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.sessions, key = { (it.key as SessionKey.Live).profileId }) { tab ->
                FilterChip(
                    selected = state.selected == tab.key,
                    onClick = { viewModel.select(tab.key) },
                    label = { Text("${tab.title} · ${tab.state.name}", maxLines = 1) }
                )
            }
        }
        var menuOpen by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { menuOpen = true }, enabled = state.previous.isNotEmpty()) { Text("Previous runs") }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                state.previous.forEach { entry ->
                    DropdownMenuItem(
                        text = { Text("${entry.profileName} · ${TimeFormat.dateTime(entry.startedAt)} · ${entry.status.name}") },
                        onClick = {
                            menuOpen = false
                            viewModel.select(SessionKey.Saved(entry.id))
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HeaderLine(header: SessionHeader) {
    val running = header.endedAt == null && header.state.isActive
    val now by produceState(System.currentTimeMillis(), running) {
        while (running) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        StateChip(header.state)
        val started = header.startedAt
        if (started != null) {
            Text(
                "Duration ${TimeFormat.duration((header.endedAt ?: now) - started)}",
                style = MaterialTheme.typography.bodySmall
            )
        }
        header.exitCode?.let { Text("Exit code $it", style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun InputBar(onSend: (String) -> Unit) {
    var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    androidx.compose.foundation.layout.Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        OutlinedTextField(
            value = text, onValueChange = { text = it }, singleLine = true,
            label = { Text("Input for the script") }, modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { onSend(text); text = "" }) { Text("Send") }
    }
}

@Composable
private fun SearchAndFilters(state: TerminalUiState, viewModel: TerminalViewModel) {
    OutlinedTextField(
        value = state.filter.query,
        onValueChange = viewModel::setQuery,
        label = { Text("Search output") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
    )
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(state.filter.showStdout, { viewModel.setShowStdout(!state.filter.showStdout) }, { Text("stdout") })
        FilterChip(state.filter.showStderr, { viewModel.setShowStderr(!state.filter.showStderr) }, { Text("stderr") })
        FilterChip(state.filter.showSystem, { viewModel.setShowSystem(!state.filter.showSystem) }, { Text("system") })
        FilterChip(state.filter.errorsOnly, { viewModel.setErrorsOnly(!state.filter.errorsOnly) }, { Text("Errors only") })
    }
}
