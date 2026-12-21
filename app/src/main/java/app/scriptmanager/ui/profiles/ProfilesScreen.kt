package app.scriptmanager.ui.profiles

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.scriptmanager.data.repository.ConflictPolicy
import app.scriptmanager.data.repository.ImportInspection
import app.scriptmanager.data.repository.ImportOptions
import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.ProfileSummary
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.domain.profile.ProfileSort
import app.scriptmanager.ui.appViewModel
import app.scriptmanager.domain.model.ExecutionState
import app.scriptmanager.ui.components.EmptyState
import app.scriptmanager.ui.components.RunControls
import app.scriptmanager.ui.components.StateChip

@Composable
fun ProfilesScreen(
    onOpen: (String) -> Unit,
    onEdit: (String?) -> Unit,
    viewModel: ProfilesViewModel = appViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var exportTarget by remember { mutableStateOf<String?>(null) }
    val prefs = remember { context.getSharedPreferences("card_form", android.content.Context.MODE_PRIVATE) }
    val cardValues = remember { mutableMapOf<String, Map<String, String>>() }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onImportFileChosen { context.contentResolver.openInputStream(uri) }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = exportTarget
        if (uri != null && id != null) viewModel.export(id) { context.contentResolver.openOutputStream(uri) }
        exportTarget = null
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Profiles", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                    enabled = !state.busy
                ) { Text("Import") }
                Button(onClick = { onEdit(null) }) { Text("New") }
            }
        }
        state.message?.let { message ->
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = viewModel::dismissMessage) { Text("Dismiss") }
                    }
                }
            }
        }
        if (state.hasAnyProfile) {
            item {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::setQuery,
                    label = { Text("Search profiles") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            item { SortAndCategoryRow(state, viewModel) }
        }
        if (!state.hasAnyProfile) {
            item {
                EmptyState(
                    title = "No profiles yet",
                    message = "Tap New to create a profile or Import to load a package. Running profiles arrives in Phase 6."
                )
            }
        } else if (state.profiles.isEmpty()) {
            item { EmptyState(title = "No matching profiles", message = "Change the search text or category.") }
        } else {
            items(state.profiles, key = { it.id }) { profile ->
                ProfileCard(
                    profile = profile,
                    runState = state.runs[profile.id]?.state ?: ExecutionState.IDLE,
                    onPlay = { viewModel.play(profile.id, cardValues[profile.id]?.takeIf { it.isNotEmpty() }) },
                    formStore = prefs,
                    onValues = { cardValues[profile.id] = it },
                    onPush = { viewModel.push(profile.id) },
                    onEnd = { viewModel.end(profile.id) },
                    onOpen = { onOpen(profile.id) },
                    onEdit = { onEdit(profile.id) },
                    onDuplicate = { viewModel.duplicate(profile.id) },
                    onExport = {
                        exportTarget = profile.id
                        exportLauncher.launch(profile.id + ".zip")
                    },
                    onDelete = { viewModel.requestDelete(profile) }
                )
            }
        }
    }

    state.pendingDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text("Delete profile?") },
            text = { Text("'${profile.name}' and its script will be deleted. Files in its working directory are kept.") },
            confirmButton = { TextButton(onClick = viewModel::confirmDelete) { Text("Delete") } },
            dismissButton = { TextButton(onClick = viewModel::cancelDelete) { Text("Cancel") } }
        )
    }
    state.importInspection?.let { inspection ->
        ImportDialog(
            inspection = inspection,
            onConfirm = viewModel::confirmImport,
            onCancel = viewModel::cancelImport
        )
    }
}

@Composable
private fun SortAndCategoryRow(state: ProfilesUiState, viewModel: ProfilesViewModel) {
    var sortMenuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            OutlinedButton(onClick = { sortMenuOpen = true }) { Text("Sort: ${state.sort.label}") }
            DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                ProfileSort.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = {
                            viewModel.setSort(option)
                            sortMenuOpen = false
                        }
                    )
                }
            }
        }
        if (state.categories.isNotEmpty()) {
            FilterChip(
                selected = state.categoryFilter == null,
                onClick = { viewModel.setCategoryFilter(null) },
                label = { Text("All") }
            )
            state.categories.forEach { category ->
                FilterChip(
                    selected = state.categoryFilter == category,
                    onClick = { viewModel.setCategoryFilter(category) },
                    label = { Text(category) }
                )
            }
        }
    }
}

@Composable
private fun ProfileCard(
    profile: ProfileSummary,
    runState: ExecutionState,
    onPlay: () -> Unit,
    onPush: () -> Unit,
    onEnd: () -> Unit,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    formStore: android.content.SharedPreferences,
    onValues: (Map<String, String>) -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    var showForm by remember { mutableStateOf(formStore.getBoolean(profile.id, false)) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clickable(onClick = onOpen)
    ) {
      Column {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(profile.name, style = MaterialTheme.typography.titleMedium)
                if (profile.description.isNotBlank()) {
                    Text(profile.description, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                }
                val dir = when (profile.workingDirMode) {
                    WorkingDirMode.APP_PRIVATE -> "App-private folder"
                    WorkingDirMode.APP_EXTERNAL -> "App external folder"
                    WorkingDirMode.SAF -> "Chosen folder (SAF)"
                }
                Text(
                    listOfNotNull(profile.category, dir).joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = showForm, onCheckedChange = {
                showForm = it
                formStore.edit().putBoolean(profile.id, it).apply()
            })
            Column {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More actions")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menuOpen = false; onEdit() })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menuOpen = false; onDuplicate() })
                    DropdownMenuItem(text = { Text("Export") }, onClick = { menuOpen = false; onExport() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StateChip(runState)
        }
        if (showForm) CardForm(profile.id, profile, onValues)
        RunControls(
            state = runState,
            profileEnabled = true,
            onPlay = onPlay,
            onPush = onPush,
            onEnd = onEnd,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
        )
      }
    }
}


@Composable
private fun ImportDialog(
    inspection: ImportInspection,
    onConfirm: (ImportOptions) -> Unit,
    onCancel: () -> Unit
) {
    val preview = inspection.preview
    val def = preview.definition
    var category by remember { mutableStateOf(def?.category.orEmpty()) }
    var policy by remember { mutableStateOf(ConflictPolicy.NEW_ID) }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Import preview") },
        text = {
            Column(
                modifier = Modifier.verticalScrollCompat(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (def != null) {
                    Text(def.name, style = MaterialTheme.typography.titleMedium)
                    Text("ID: ${def.id}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "${def.variables.size} variables, ${preview.extraFiles.size} extra files",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "The profile uses the app-private working directory. Nothing is executed on import.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                preview.allIssues.forEach { issue ->
                    Text(
                        (if (issue.severity == IssueSeverity.ERROR) "Error: " else "Warning: ") + issue.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (issue.severity == IssueSeverity.ERROR) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface
                    )
                }
                if (!preview.hasErrors) {
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (inspection.conflict) {
                        Text("A profile with this ID already exists.", style = MaterialTheme.typography.bodyMedium)
                        ConflictOption("Import as a new copy", policy == ConflictPolicy.NEW_ID) { policy = ConflictPolicy.NEW_ID }
                        ConflictOption("Replace the existing profile", policy == ConflictPolicy.REPLACE) { policy = ConflictPolicy.REPLACE }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !preview.hasErrors,
                onClick = { onConfirm(ImportOptions(policy, category.ifBlank { null })) }
            ) { Text("Import") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

@Composable
private fun ConflictOption(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Modifier.verticalScrollCompat(): Modifier =
    this.then(Modifier.verticalScroll(rememberScrollState()))
