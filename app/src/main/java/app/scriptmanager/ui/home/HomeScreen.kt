package app.scriptmanager.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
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
import app.scriptmanager.data.repository.BinaryRepository
import app.scriptmanager.data.repository.HistoryRepository
import app.scriptmanager.data.repository.ProfileRepository
import app.scriptmanager.domain.model.BinarySummary
import app.scriptmanager.domain.model.HistoryEntry
import app.scriptmanager.domain.model.ProfileSummary
import app.scriptmanager.ui.appViewModel
import app.scriptmanager.ui.components.BinaryRow
import app.scriptmanager.ui.components.ScreenTitle
import app.scriptmanager.ui.components.SectionCard
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class HomeUiState(
    val profileCount: Int = 0,
    val recentProfiles: List<ProfileSummary> = emptyList(),
    val binaries: List<BinarySummary> = emptyList(),
    val activeCount: Int = 0,
    val recentHistory: List<HistoryEntry> = emptyList()
)

class HomeViewModel(
    profileRepository: ProfileRepository,
    binaryRepository: BinaryRepository,
    historyRepository: HistoryRepository
) : ViewModel() {
    val uiState: StateFlow<HomeUiState> = combine(
        profileRepository.profiles,
        binaryRepository.binaries,
        historyRepository.activeCount,
        historyRepository.recent(5)
    ) { profiles, binaries, active, history ->
        HomeUiState(
            profileCount = profiles.size,
            recentProfiles = profiles.take(3),
            binaries = binaries,
            activeCount = active,
            recentHistory = history
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())
}

@Composable
fun HomeScreen(viewModel: HomeViewModel = appViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        item { ScreenTitle("Home") }
        item {
            SectionCard("Active scripts") {
                Text("${state.activeCount}", style = MaterialTheme.typography.displaySmall)
                Text("${state.profileCount} profiles", style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            SectionCard("Binaries") {
                state.binaries.forEach { BinaryRow(it) }
            }
        }
        item {
            SectionCard("Recent profiles") {
                if (state.recentProfiles.isEmpty()) {
                    Text("No profiles yet.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    state.recentProfiles.forEach { Text(it.name, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
        item {
            SectionCard("Recent executions") {
                if (state.recentHistory.isEmpty()) {
                    Text("No executions yet.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    state.recentHistory.forEach {
                        Text(
                            "${it.profileName} · ${it.status.name} · ${TimeFormat.dateTime(it.startedAt)}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
    }
}
