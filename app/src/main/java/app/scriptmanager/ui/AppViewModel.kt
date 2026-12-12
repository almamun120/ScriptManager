package app.scriptmanager.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.scriptmanager.data.repository.SettingsRepository
import app.scriptmanager.domain.model.AppSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class AppViewModel(settingsRepository: SettingsRepository) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
}
