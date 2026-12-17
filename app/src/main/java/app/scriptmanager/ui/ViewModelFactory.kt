package app.scriptmanager.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import app.scriptmanager.AppContainer
import app.scriptmanager.ScriptManagerApp
import app.scriptmanager.ui.binaries.BinariesViewModel
import app.scriptmanager.ui.history.HistoryViewModel
import app.scriptmanager.ui.home.HomeViewModel
import app.scriptmanager.ui.profiles.ProfilesViewModel
import app.scriptmanager.ui.settings.SettingsViewModel
import app.scriptmanager.ui.terminal.TerminalViewModel

class ViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
        AppViewModel::class.java -> AppViewModel(container.settingsRepository)
        HomeViewModel::class.java -> HomeViewModel(
            container.profileRepository,
            container.binaryRepository,
            container.historyRepository
        )
        ProfilesViewModel::class.java -> ProfilesViewModel(container.profileRepository, container.scriptEngine)
        BinariesViewModel::class.java -> BinariesViewModel(
            container.binaryRepository,
            container.binaryManager,
            container.settingsRepository
        )
        HistoryViewModel::class.java -> HistoryViewModel(container.historyRepository)
        TerminalViewModel::class.java -> TerminalViewModel(
            container.scriptEngine,
            container.historyRepository,
            container.logReader,
            container.settingsRepository
        )
        SettingsViewModel::class.java -> SettingsViewModel(container.settingsRepository, container.appPaths, container.updateScheduler)
        else -> throw IllegalArgumentException("Unknown ViewModel: ${modelClass.name}")
    } as T
}

@Composable
inline fun <reified VM : ViewModel> appViewModel(): VM {
    val app = LocalContext.current.applicationContext as ScriptManagerApp
    return viewModel(factory = app.container.viewModelFactory)
}
