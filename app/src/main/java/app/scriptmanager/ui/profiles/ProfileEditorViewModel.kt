package app.scriptmanager.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.scriptmanager.core.storage.WorkingDirectoryResolver
import app.scriptmanager.data.repository.ProfileRepository
import app.scriptmanager.data.repository.SaveResult
import app.scriptmanager.data.repository.SettingsRepository
import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.ProfileDefinition
import app.scriptmanager.domain.model.ValidationIssue
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.domain.model.WorkingDirSpec
import app.scriptmanager.domain.profile.FormParsing
import app.scriptmanager.domain.profile.ProfileRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EditorUiState(
    val loading: Boolean = true,
    val notFound: Boolean = false,
    val isNew: Boolean = true,
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val category: String = "",
    val scriptFilename: String = "main.sh",
    val scriptContent: String = "",
    val argsText: String = "",
    val envText: String = "",
    val variablesText: String = "",
    val workingMode: WorkingDirMode = WorkingDirMode.APP_PRIVATE,
    val subPath: String = "",
    val safUri: String? = null,
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
    val issues: List<ValidationIssue> = emptyList(),
    val dirCheckMessage: String? = null,
    val dirCheckOk: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false
)

class ProfileEditorViewModel(
    private val profileId: String?,
    private val repository: ProfileRepository,
    private val settings: SettingsRepository,
    private val resolver: WorkingDirectoryResolver
) : ViewModel() {

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            if (profileId == null) {
                val defaultUri = settings.settings.first().defaultWorkingDirUri
                _state.value = EditorUiState(
                    loading = false,
                    isNew = true,
                    workingMode = if (defaultUri != null) WorkingDirMode.SAF else WorkingDirMode.APP_PRIVATE,
                    safUri = defaultUri
                )
            } else {
                val def = repository.load(profileId)
                _state.value = if (def == null) {
                    EditorUiState(loading = false, notFound = true, isNew = false)
                } else {
                    EditorUiState(
                        loading = false,
                        isNew = false,
                        id = def.id,
                        name = def.name,
                        description = def.description,
                        category = def.category.orEmpty(),
                        scriptFilename = def.scriptFilename,
                        scriptContent = def.scriptContent,
                        argsText = FormParsing.formatArgs(def.args),
                        envText = FormParsing.formatEnv(def.env),
                        variablesText = FormParsing.formatVariables(def.variables),
                        workingMode = def.workingDir.mode,
                        subPath = def.workingDir.subPath.orEmpty(),
                        safUri = def.workingDir.safUri,
                        enabled = def.enabled,
                        createdAt = def.createdAt
                    )
                }
            }
        }
    }

    fun edit(transform: (EditorUiState) -> EditorUiState) = _state.update(transform)

    fun checkWorkingDirectory() {
        val s = _state.value
        val spec = workingDirSpec(s)
        val id = s.id.ifBlank { ProfileRules.slugify(s.name) }
        viewModelScope.launch {
            val check = withContext(Dispatchers.IO) { resolver.validate(id, spec) }
            _state.update { it.copy(dirCheckMessage = check.message, dirCheckOk = check.ok) }
        }
    }

    fun save() {
        val s = _state.value
        if (s.saving) return
        val env = FormParsing.parseEnv(s.envText)
        val variables = FormParsing.parseVariables(s.variablesText)
        val preIssues = env.issues + variables.issues
        if (preIssues.any { it.severity == IssueSeverity.ERROR }) {
            _state.update { it.copy(issues = preIssues) }
            return
        }
        val definition = ProfileDefinition(
            id = s.id,
            name = s.name.trim(),
            description = s.description.trim(),
            scriptFilename = s.scriptFilename.trim(),
            scriptContent = s.scriptContent,
            workingDir = workingDirSpec(s),
            args = FormParsing.parseArgs(s.argsText),
            env = env.env,
            category = s.category.trim().ifBlank { null },
            enabled = s.enabled,
            variables = variables.variables,
            createdAt = s.createdAt
        )
        _state.update { it.copy(saving = true, issues = emptyList()) }
        viewModelScope.launch {
            if (definition.workingDir.mode != WorkingDirMode.APP_PRIVATE) {
                val id = s.id.ifBlank { ProfileRules.slugify(s.name) }
                val check = withContext(Dispatchers.IO) { resolver.validate(id, definition.workingDir) }
                if (!check.ok) {
                    _state.update {
                        it.copy(
                            saving = false,
                            issues = listOf(ValidationIssue(IssueSeverity.ERROR, "working_directory", check.message))
                        )
                    }
                    return@launch
                }
            }
            when (val result = if (s.isNew) repository.create(definition) else repository.update(definition)) {
                is SaveResult.Success -> _state.update { it.copy(saving = false, saved = true) }
                is SaveResult.Failure -> _state.update { it.copy(saving = false, issues = result.issues) }
            }
        }
    }

    private fun workingDirSpec(s: EditorUiState) = WorkingDirSpec(
        mode = s.workingMode,
        subPath = s.subPath.trim().ifBlank { null }.takeIf { s.workingMode != WorkingDirMode.SAF },
        safUri = s.safUri.takeIf { s.workingMode == WorkingDirMode.SAF }
    )
}
