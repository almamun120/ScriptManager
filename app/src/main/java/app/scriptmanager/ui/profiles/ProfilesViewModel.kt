package app.scriptmanager.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.scriptmanager.data.execution.RunInfo
import app.scriptmanager.data.execution.ScriptEngine
import app.scriptmanager.data.repository.DeleteResult
import app.scriptmanager.data.repository.ImportInspection
import app.scriptmanager.data.repository.ImportOptions
import app.scriptmanager.data.repository.ImportResult
import app.scriptmanager.data.repository.ProfileRepository
import app.scriptmanager.domain.model.ProfileSummary
import app.scriptmanager.domain.profile.ProfileListing
import app.scriptmanager.domain.profile.ProfileSort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

data class ProfilesUiState(
    val hasAnyProfile: Boolean = false,
    val profiles: List<ProfileSummary> = emptyList(),
    val categories: List<String> = emptyList(),
    val query: String = "",
    val sort: ProfileSort = ProfileSort.MODIFIED,
    val categoryFilter: String? = null,
    val message: String? = null,
    val importInspection: ImportInspection? = null,
    val pendingDelete: ProfileSummary? = null,
    val busy: Boolean = false,
    val runs: Map<String, RunInfo> = emptyMap()
)

class ProfilesViewModel(
    private val repository: ProfileRepository,
    private val engine: ScriptEngine
) : ViewModel() {

    private data class Transient(
        val message: String? = null,
        val importInspection: ImportInspection? = null,
        val pendingDelete: ProfileSummary? = null,
        val busy: Boolean = false
    )

    private val query = MutableStateFlow("")
    private val sort = MutableStateFlow(ProfileSort.MODIFIED)
    private val categoryFilter = MutableStateFlow<String?>(null)
    private val transient = MutableStateFlow(Transient())
    private var importFile: File? = null

    private val base: StateFlow<ProfilesUiState> = combine(
        repository.profiles, query, sort, categoryFilter, transient
    ) { all, q, s, c, t ->
        val categories = ProfileListing.categories(all)
        val activeCategory = c?.takeIf { it in categories }
        ProfilesUiState(
            hasAnyProfile = all.isNotEmpty(),
            profiles = ProfileListing.filterAndSort(all, q, s, activeCategory),
            categories = categories,
            query = q,
            sort = s,
            categoryFilter = activeCategory,
            message = t.message,
            importInspection = t.importInspection,
            pendingDelete = t.pendingDelete,
            busy = t.busy
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfilesUiState())

    val uiState: StateFlow<ProfilesUiState> = combine(base, engine.runs) { state, runs -> state.copy(runs = runs) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfilesUiState())

    init {
        viewModelScope.launch { engine.events.collect { text -> transient.update { it.copy(message = text) } } }
    }

    fun play(id: String, values: Map<String, String>? = null) = engine.play(id, values)
    fun push(id: String) = engine.push(id)
    fun end(id: String) = engine.end(id)

    fun setQuery(value: String) { query.value = value }
    fun setSort(value: ProfileSort) { sort.value = value }
    fun setCategoryFilter(value: String?) { categoryFilter.value = value }
    fun dismissMessage() = transient.update { it.copy(message = null) }

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { repository.setEnabled(id, enabled) }
    }

    fun duplicate(id: String) {
        viewModelScope.launch {
            val newId = repository.duplicate(id)
            transient.update {
                it.copy(message = if (newId != null) "Profile duplicated." else "Could not duplicate the profile.")
            }
        }
    }

    fun requestDelete(profile: ProfileSummary) = transient.update { it.copy(pendingDelete = profile) }
    fun cancelDelete() = transient.update { it.copy(pendingDelete = null) }

    fun confirmDelete() {
        val profile = transient.value.pendingDelete ?: return
        transient.update { it.copy(pendingDelete = null) }
        viewModelScope.launch {
            val text = when (repository.delete(profile.id)) {
                DeleteResult.Deleted -> "Deleted '${profile.name}'."
                DeleteResult.ActiveRun -> "'${profile.name}' is running. Stop it before deleting."
                DeleteResult.NotFound -> "Profile not found."
            }
            transient.update { it.copy(message = text) }
        }
    }

    fun export(id: String, openOutput: () -> OutputStream?) {
        viewModelScope.launch(Dispatchers.IO) {
            transient.update { it.copy(busy = true) }
            val text = try {
                val out = openOutput() ?: throw IOException("Could not open the destination file.")
                val ok = out.use { repository.export(id, it) }
                if (ok) "Profile exported." else "Profile not found."
            } catch (e: Exception) {
                "Export failed: ${e.message}"
            }
            transient.update { it.copy(busy = false, message = text) }
        }
    }

    fun onImportFileChosen(openInput: () -> InputStream?) {
        viewModelScope.launch(Dispatchers.IO) {
            transient.update { it.copy(busy = true) }
            val file = repository.newImportTempFile()
            try {
                val input = openInput() ?: throw IOException("Could not open the selected file.")
                input.use { copyLimited(it, file, MAX_IMPORT_FILE_BYTES) }
                importFile?.delete()
                importFile = file
                val inspection = repository.inspectPackage(file)
                transient.update { it.copy(busy = false, importInspection = inspection) }
            } catch (e: Exception) {
                file.delete()
                transient.update { it.copy(busy = false, message = "Could not read the package: ${e.message}") }
            }
        }
    }

    fun cancelImport() {
        importFile?.delete()
        importFile = null
        transient.update { it.copy(importInspection = null) }
    }

    fun confirmImport(options: ImportOptions) {
        val file = importFile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            transient.update { it.copy(busy = true, importInspection = null) }
            val text = when (val result = repository.importPackage(file, options)) {
                is ImportResult.Success -> "Imported '${result.name}'. Nothing was executed."
                is ImportResult.Failure -> "Import failed: " + result.issues.joinToString("; ") { it.message }
            }
            file.delete()
            importFile = null
            transient.update { it.copy(busy = false, message = text) }
        }
    }

    override fun onCleared() {
        importFile?.delete()
        super.onCleared()
    }

    private fun copyLimited(input: InputStream, target: File, limit: Long) {
        var total = 0L
        target.outputStream().use { output ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) throw IOException("The file is larger than ${limit / (1024 * 1024)} MB.")
                output.write(buffer, 0, read)
            }
        }
    }

    private companion object {
        const val MAX_IMPORT_FILE_BYTES = 60L * 1024 * 1024
    }
}
