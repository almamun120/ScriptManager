package app.scriptmanager.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.scriptmanager.data.execution.RunInfo
import app.scriptmanager.data.execution.ScriptEngine
import app.scriptmanager.data.repository.ProfileRepository
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.ProfileDefinition
import app.scriptmanager.domain.model.ValidationIssue
import app.scriptmanager.domain.variables.FormEngine
import app.scriptmanager.domain.variables.VariableDef
import app.scriptmanager.domain.variables.VariableParser
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DetailUiState(
    val loading: Boolean = true,
    val notFound: Boolean = false,
    val profile: ProfileDefinition? = null,
    val defs: List<VariableDef> = emptyList(),
    val variableIssues: List<ValidationIssue> = emptyList(),
    val values: Map<String, String> = emptyMap(),
    val errors: Map<String, String> = emptyMap(),
    val message: String? = null,
    val environmentPreview: List<String>? = null,
    val run: RunInfo? = null,
    val output: List<LogLine> = emptyList()
)

class ProfileDetailViewModel(
    private val profileId: String,
    private val repository: ProfileRepository,
    private val engine: ScriptEngine
) : ViewModel() {

    private val _state = MutableStateFlow(DetailUiState())
    val state: StateFlow<DetailUiState> = _state.asStateFlow()
    private var persistJob: Job? = null

    init {
        viewModelScope.launch { engine.runs.collect { runs -> _state.update { it.copy(run = runs[profileId]) } } }
        viewModelScope.launch { engine.output(profileId).lines.collect { lines -> _state.update { it.copy(output = lines) } } }
        viewModelScope.launch { engine.events.collect { text -> _state.update { it.copy(message = text) } } }
        viewModelScope.launch {
            val profile = repository.load(profileId)
            if (profile == null) {
                _state.update { it.copy(loading = false, notFound = true) }
                return@launch
            }
            val parsed = VariableParser.parse(profile.variables)
            val stored = repository.loadValues(profileId)
            _state.value = _state.value.copy(
                loading = false,
                profile = profile,
                defs = if (parsed.hasErrors) emptyList() else parsed.defs,
                variableIssues = parsed.issues,
                values = FormEngine.initialValues(parsed.defs, stored)
            )
        }
    }

    fun setValue(name: String, value: String) {
        _state.update {
            it.copy(
                values = it.values + (name to value),
                errors = it.errors - name,
                message = null,
                environmentPreview = null
            )
        }
        schedulePersist()
    }

    fun pressButton(def: VariableDef) {
        val action = def.action ?: return
        _state.update {
            it.copy(
                values = FormEngine.applyButton(it.defs, it.values, action),
                errors = emptyMap(),
                message = null,
                environmentPreview = null
            )
        }
        schedulePersist()
    }

    fun resetAll() {
        _state.update {
            it.copy(values = FormEngine.resetAll(it.defs), errors = emptyMap(), message = "All values were reset to their defaults.", environmentPreview = null)
        }
        schedulePersist()
    }

    fun validate() {
        val s = _state.value
        val errors = FormEngine.validateForRun(s.defs, s.values)
        _state.update {
            it.copy(
                errors = errors.associate { e -> e.name to e.message },
                message = if (errors.isEmpty()) "All inputs are valid." else "${errors.size} input(s) need attention."
            )
        }
    }

    fun toggleEnvironmentPreview() {
        val s = _state.value
        if (s.environmentPreview != null) {
            _state.update { it.copy(environmentPreview = null) }
            return
        }
        val secrets = FormEngine.secretEnvironmentNames(s.defs)
        val lines = FormEngine.toEnvironment(s.defs, s.values).map { (key, value) ->
            val shown = if (key in secrets && value.isNotEmpty()) "***" else value.replace("\n", "\\n")
            "$key=$shown"
        }
        _state.update { it.copy(environmentPreview = lines) }
    }

    /** Starts the script with the current form values (secrets stay in memory only). */
    fun play() {
        val s = _state.value
        engine.play(profileId, s.values)
    }

    fun push() = engine.push(profileId)
    fun end() = engine.end(profileId)

    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** Secrets are never written to storage. */
    private fun schedulePersist() {
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(250)
            val s = _state.value
            val secretNames = s.defs.filter { it.isSecret }.map { it.name }.toSet()
            repository.saveValues(profileId, s.values.filterKeys { it !in secretNames })
        }
    }

    val hasVariableErrors: Boolean
        get() = _state.value.variableIssues.any { it.severity == IssueSeverity.ERROR }
}
