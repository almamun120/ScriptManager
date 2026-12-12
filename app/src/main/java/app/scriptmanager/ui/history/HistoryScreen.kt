package app.scriptmanager.ui.history

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class HistoryViewModel(historyRepository: HistoryRepository) : ViewModel() {
    val entries: StateFlow<List<HistoryEntry>> = historyRepository.all
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@Composable
fun HistoryScreen(viewModel: HistoryViewModel = appViewModel()) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("History")
        if (entries.isEmpty()) {
            EmptyState(
                title = "No executions yet",
                message = "Finished and running executions are listed here."
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                items(entries, key = { it.id }) { entry ->
                    SectionCard(entry.profileName) {
                        Text("Status: ${entry.status.name}", style = MaterialTheme.typography.bodyMedium)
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
                    }
                }
            }
        }
    }
}
