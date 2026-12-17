package app.scriptmanager.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.scriptmanager.core.util.TimeFormat
import app.scriptmanager.data.repository.HistoryRepository
import app.scriptmanager.domain.model.HistoryEntry
import app.scriptmanager.ui.appViewModel
import app.scriptmanager.ui.components.EmptyState
import app.scriptmanager.ui.components.ScreenTitle
import app.scriptmanager.ui.components.SectionCard
import app.scriptmanager.ui.components.StateChip
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HistoryViewModel(private val historyRepository: HistoryRepository) : ViewModel() {
    val entries: StateFlow<List<HistoryEntry>> = historyRepository.all
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Removes one finished run and its log file. Active runs are refused by the repository. */
    fun delete(id: Long) {
        viewModelScope.launch { historyRepository.delete(id) }
    }

    fun clearFinished() {
        viewModelScope.launch { historyRepository.clearFinished() }
    }
}

@Composable
fun HistoryScreen(onOpenLog: (Long) -> Unit, viewModel: HistoryViewModel = appViewModel()) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ScreenTitle("History")
            if (entries.any { !it.status.isActive }) {
                TextButton(onClick = { confirmClear = true }, modifier = Modifier.padding(end = 8.dp)) {
                    Text("Clear finished")
                }
            }
        }
        if (entries.isEmpty()) {
            EmptyState(
                title = "No executions yet",
                message = "Finished and running executions are listed here."
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                items(entries, key = { it.id }) { entry ->
                    SectionCard(entry.profileName) {
                        StateChip(entry.status)
                        Text("Started: ${TimeFormat.dateTime(entry.startedAt)}", style = MaterialTheme.typography.bodySmall)
                        entry.endedAt?.let {
                            Text("Ended: ${TimeFormat.dateTime(it)}", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Duration: ${TimeFormat.duration(it - entry.startedAt)}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        entry.exitCode?.let {
                            Text("Exit code: $it", style = MaterialTheme.typography.bodySmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onOpenLog(entry.id) }, enabled = entry.logPath != null) {
                                Text("View log")
                            }
                            if (!entry.status.isActive) {
                                TextButton(onClick = { viewModel.delete(entry.id) }) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear finished runs?") },
            text = { Text("All finished runs and their log files are deleted. Running scripts are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    viewModel.clearFinished()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
}
