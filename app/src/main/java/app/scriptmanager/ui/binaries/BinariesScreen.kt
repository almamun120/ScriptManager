package app.scriptmanager.ui.binaries

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.scriptmanager.core.util.ByteFormat
import app.scriptmanager.core.util.TimeFormat
import app.scriptmanager.data.binaries.BinaryManager
import app.scriptmanager.domain.model.BinaryStatus
import app.scriptmanager.ui.appViewModel
import app.scriptmanager.ui.components.ScreenTitle
import app.scriptmanager.ui.components.label

@Composable
fun BinariesScreen(viewModel: BinariesViewModel = appViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var uninstallTarget by remember { mutableStateOf<BinaryItem?>(null) }
    var versionsTarget by remember { mutableStateOf<BinaryItem?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        item { ScreenTitle("Binaries") }
        item {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    if (state.manifestSource.isBlank()) "No download source is configured. Set a manifest URL in Settings."
                    else "Source: ${state.manifestSource}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Device ABIs: ${state.abis}. Downloads and update checks need an internet connection; everything else works offline.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = viewModel::checkForUpdates, enabled = !state.checking) {
                    Text(if (state.checking) "Checking…" else "Check for updates")
                }
                state.message?.let { message ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 16.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = viewModel::dismissMessage) { Text("Dismiss") }
                        }
                    }
                }
            }
        }
        items(state.items, key = { it.summary.id.name }) { item ->
            BinaryCard(
                item = item,
                onInstall = { viewModel.install(item.summary.id) },
                onUpdate = { viewModel.install(item.summary.id) },
                onReinstall = { viewModel.reinstall(item.summary.id) },
                onTest = { viewModel.test(item.summary.id) },
                onCancel = { viewModel.cancel(item.summary.id) },
                onUninstall = { uninstallTarget = item },
                onChooseVersion = { versionsTarget = item }
            )
        }
    }

    uninstallTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { uninstallTarget = null },
            title = { Text("Uninstall ${item.summary.id.displayName}?") },
            text = { Text("The downloaded files are deleted. You can install it again later.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.uninstall(item.summary.id)
                    uninstallTarget = null
                }) { Text("Uninstall") }
            },
            dismissButton = { TextButton(onClick = { uninstallTarget = null }) { Text("Cancel") } }
        )
    }
    versionsTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { versionsTarget = null },
            title = { Text("${item.summary.id.displayName} versions") },
            text = {
                Column {
                    if (item.versions.isEmpty()) {
                        Text("No versions are known. Check for updates first.")
                    }
                    item.versions.forEach { version ->
                        TextButton(onClick = {
                            viewModel.install(item.summary.id, version)
                            versionsTarget = null
                        }) { Text("Install $version") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { versionsTarget = null }) { Text("Close") } }
        )
    }
}

@Composable
private fun BinaryCard(
    item: BinaryItem,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
    onReinstall: () -> Unit,
    onTest: () -> Unit,
    onCancel: () -> Unit,
    onUninstall: () -> Unit,
    onChooseVersion: () -> Unit
) {
    val summary = item.summary
    val operation = item.operation
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(summary.id.displayName, style = MaterialTheme.typography.titleMedium)
                val shown = operation?.phase?.toStatus() ?: summary.status
                Text(
                    if (operation == null && summary.updateAvailable) "Update available" else shown.label(),
                    style = MaterialTheme.typography.labelLarge,
                    color = when (shown) {
                        BinaryStatus.INSTALLED -> MaterialTheme.colorScheme.primary
                        BinaryStatus.FAILED -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            summary.id.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (summary.status == BinaryStatus.INSTALLED || summary.version != null) {
                Text("Installed version: ${summary.version ?: "unknown"}", style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                "Latest version: ${summary.latestVersion ?: "unknown"}" +
                    (summary.lastCheckedAt?.let { " (checked ${TimeFormat.dateTime(it)})" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (operation != null) OperationProgress(operation)
            summary.lastError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (summary.id.supportedInitially) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when {
                        operation != null -> OutlinedButton(onClick = onCancel) { Text("Cancel") }
                        summary.status == BinaryStatus.INSTALLED -> {
                            if (summary.updateAvailable) Button(onClick = onUpdate) { Text("Update") }
                            OutlinedButton(onClick = onTest) { Text("Test") }
                            OutlinedButton(onClick = onReinstall) { Text("Reinstall") }
                            OutlinedButton(onClick = onChooseVersion) { Text("Versions") }
                            OutlinedButton(onClick = onUninstall) { Text("Uninstall") }
                        }
                        else -> {
                            Button(onClick = onInstall) { Text(if (summary.status == BinaryStatus.FAILED) "Retry install" else "Install") }
                            OutlinedButton(onClick = onChooseVersion) { Text("Versions") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OperationProgress(operation: BinaryManager.Operation) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        operation.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        val total = operation.totalBytes
        if (operation.phase == BinaryManager.Phase.DOWNLOADING && total != null && total > 0) {
            LinearProgressIndicator(
                progress = { (operation.bytesDone.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "${ByteFormat.size(operation.bytesDone)} of ${ByteFormat.size(total)} · ${ByteFormat.speed(operation.speedBytesPerSecond)}",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (operation.phase == BinaryManager.Phase.DOWNLOADING) {
                Text(
                    "${ByteFormat.size(operation.bytesDone)} · ${ByteFormat.speed(operation.speedBytesPerSecond)}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

private fun BinaryManager.Phase.toStatus(): BinaryStatus = when (this) {
    BinaryManager.Phase.PREPARING -> BinaryStatus.PREPARING
    BinaryManager.Phase.DOWNLOADING -> BinaryStatus.DOWNLOADING
    BinaryManager.Phase.VERIFYING -> BinaryStatus.VERIFYING
    BinaryManager.Phase.EXTRACTING -> BinaryStatus.EXTRACTING
    BinaryManager.Phase.TESTING -> BinaryStatus.TESTING
}
