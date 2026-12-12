package app.scriptmanager.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.scriptmanager.core.storage.AppPaths
import app.scriptmanager.data.binaries.UpdateScheduler
import app.scriptmanager.data.repository.SettingsRepository
import app.scriptmanager.domain.model.AppSettings
import app.scriptmanager.domain.model.ThemeMode
import app.scriptmanager.ui.appViewModel
import app.scriptmanager.ui.components.ScreenTitle
import app.scriptmanager.ui.components.SectionCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val storagePaths: List<Pair<String, String>> = emptyList(),
    val errorMessage: String? = null,
    val manifestUrlError: String? = null
)

class SettingsViewModel(
    private val repository: SettingsRepository,
    paths: AppPaths,
    private val updateScheduler: UpdateScheduler
) : ViewModel() {

    private val storagePaths = paths.describe()
    private val errorMessage = MutableStateFlow<String?>(null)
    private val manifestUrlError = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.settings, errorMessage, manifestUrlError
    ) { settings, error, manifestError ->
        SettingsUiState(settings, storagePaths, error, manifestError)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        SettingsUiState(storagePaths = storagePaths)
    )

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { repository.setThemeMode(mode) }

    fun setDynamicColor(enabled: Boolean) = viewModelScope.launch { repository.setDynamicColor(enabled) }

    fun setAutoUpdateCheck(enabled: Boolean) = viewModelScope.launch {
        repository.setAutoUpdateCheck(enabled)
        updateScheduler.apply(enabled)
    }

    fun setLogTimestamps(enabled: Boolean) = viewModelScope.launch { repository.setLogTimestamps(enabled) }

    fun setDefaultWorkingDir(uri: String?) {
        errorMessage.value = null
        viewModelScope.launch { repository.setDefaultWorkingDirUri(uri) }
    }

    fun reportError(message: String) {
        errorMessage.value = message
    }

    fun saveManifestUrl(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isNotEmpty() && !url.startsWith("https://")) {
            manifestUrlError.value = "Only https:// URLs are allowed."
            return
        }
        manifestUrlError.value = null
        viewModelScope.launch { repository.setBinaryManifestUrl(url) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel = appViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = state.settings
    val context = LocalContext.current
    val permissionFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                settings.defaultWorkingDirUri?.let { old ->
                    runCatching {
                        context.contentResolver.releasePersistableUriPermission(Uri.parse(old), permissionFlags)
                    }
                }
                context.contentResolver.takePersistableUriPermission(uri, permissionFlags)
                viewModel.setDefaultWorkingDir(uri.toString())
            } catch (e: SecurityException) {
                viewModel.reportError("Could not keep access to the selected folder: ${e.message}")
            }
        }
    }

    val folderLabel = remember(settings.defaultWorkingDirUri) {
        settings.defaultWorkingDirUri?.let { uriString ->
            DocumentFile.fromTreeUri(context, Uri.parse(uriString))?.name ?: uriString
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        ScreenTitle("Settings")

        SectionCard("Appearance") {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ThemeMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = settings.themeMode == mode,
                        onClick = { viewModel.setThemeMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size)
                    ) {
                        Text(mode.name.lowercase().replaceFirstChar { it.uppercase() })
                    }
                }
            }
            val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            SwitchRow(
                title = "Dynamic colors",
                subtitle = if (dynamicSupported) "Use wallpaper colors" else "Requires Android 12 or newer",
                checked = settings.dynamicColor && dynamicSupported,
                enabled = dynamicSupported,
                onCheckedChange = viewModel::setDynamicColor
            )
        }

        SectionCard("Default working directory") {
            Text(
                folderLabel ?: "App-private default",
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                "A folder chosen here is a SAF location. Scripts run in a staging directory and results are synced to it (Phase 6).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { folderPicker.launch(null) }) { Text("Choose folder") }
                OutlinedButton(
                    onClick = {
                        settings.defaultWorkingDirUri?.let { old ->
                            runCatching {
                                context.contentResolver.releasePersistableUriPermission(Uri.parse(old), permissionFlags)
                            }
                        }
                        viewModel.setDefaultWorkingDir(null)
                    },
                    enabled = settings.defaultWorkingDirUri != null
                ) { Text("Reset") }
            }
            state.errorMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }

        SectionCard("Binary downloads") {
            var urlText by remember(settings.binaryManifestUrl) { mutableStateOf(settings.binaryManifestUrl) }
            OutlinedTextField(
                value = urlText,
                onValueChange = { urlText = it },
                label = { Text("Binary manifest URL (https, empty = built-in default)") },
                singleLine = true,
                isError = state.manifestUrlError != null,
                supportingText = { state.manifestUrlError?.let { Text(it) } },
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = { viewModel.saveManifestUrl(urlText) }) { Text("Save") }
            SwitchRow(
                title = "Check for updates automatically",
                subtitle = "Requires internet access",
                checked = settings.autoUpdateCheck,
                onCheckedChange = viewModel::setAutoUpdateCheck
            )
        }

        SectionCard("Logging") {
            SwitchRow(
                title = "Timestamps in logs",
                subtitle = "Secret variables are always masked",
                checked = settings.logTimestamps,
                onCheckedChange = viewModel::setLogTimestamps
            )
        }

        SectionCard("Storage") {
            state.storagePaths.forEach { (label, path) ->
                Column {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    Text(
                        path,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
