package app.scriptmanager.ui.binaries

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.scriptmanager.data.binaries.BinaryManager
import app.scriptmanager.data.repository.BinaryRepository
import app.scriptmanager.data.repository.SettingsRepository
import app.scriptmanager.domain.model.BinaryId
import app.scriptmanager.domain.model.BinarySummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BinaryItem(
    val summary: BinarySummary,
    val operation: BinaryManager.Operation?,
    val versions: List<String>
)

data class BinariesUiState(
    val items: List<BinaryItem> = emptyList(),
    val checking: Boolean = false,
    val manifestSource: String = "",
    val abis: String = "",
    val message: String? = null
)

class BinariesViewModel(
    repository: BinaryRepository,
    private val manager: BinaryManager,
    settings: SettingsRepository
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch { manager.events.collect { message.value = it } }
    }

    private val base: StateFlow<BinariesUiState> = combine(
        repository.binaries, manager.operations, manager.manifest, manager.checking, settings.settings
    ) { binaries, operations, manifest, checking, appSettings ->
        BinariesUiState(
            items = binaries.map { summary ->
                BinaryItem(summary, operations[summary.id], manager.availableVersions(summary.id, manifest))
            },
            checking = checking,
            manifestSource = appSettings.binaryManifestUrl.ifBlank { app.scriptmanager.BuildConfig.DEFAULT_MANIFEST_URL },
            abis = manager.deviceAbis.joinToString()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BinariesUiState())

    val uiState: StateFlow<BinariesUiState> = combine(base, message) { state, text -> state.copy(message = text) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BinariesUiState())

    fun dismissMessage() { message.value = null }
    fun checkForUpdates() = manager.checkForUpdates()
    fun install(id: BinaryId, version: String? = null) = manager.startInstall(id, version)
    fun reinstall(id: BinaryId) = manager.startInstall(id, null, reinstall = true)
    fun test(id: BinaryId) = manager.startTest(id)
    fun uninstall(id: BinaryId) = manager.startUninstall(id)
    fun cancel(id: BinaryId) = manager.cancel(id)
}
