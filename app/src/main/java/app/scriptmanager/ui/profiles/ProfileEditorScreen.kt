package app.scriptmanager.ui.profiles

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.scriptmanager.ScriptManagerApp
import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.ValidationIssue
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.domain.variables.VariableSamples
import app.scriptmanager.ui.components.EmptyState

private const val SHELL_TEMPLATE =
    "#!/bin/sh\n# Installed binaries will be on PATH when the profile runs.\necho \"Hello from Script Manager\"\n"

@Composable
fun ProfileEditorScreen(profileId: String?, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as ScriptManagerApp
    val viewModel: ProfileEditorViewModel = viewModel(
        key = "profile-editor-" + (profileId ?: "new"),
        factory = app.container.profileEditorFactory(profileId)
    )
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.saved) {
        if (state.saved) onClose()
    }

    if (state.loading) {
        Text("Loading…", modifier = Modifier.padding(16.dp))
        return
    }
    if (state.notFound) {
        Column(Modifier.fillMaxSize()) {
            EmptyState("Profile not found", "It may have been deleted.")
            TextButton(onClick = onClose, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Back") }
        }
        return
    }

    val permissionFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, permissionFlags)
                viewModel.edit {
                    it.copy(safUri = uri.toString(), workingMode = WorkingDirMode.SAF, dirCheckMessage = null)
                }
            } catch (e: SecurityException) {
                viewModel.edit {
                    it.copy(dirCheckMessage = "Could not keep access to the folder: ${e.message}", dirCheckOk = false)
                }
            }
        }
    }
    val folderLabel = remember(state.safUri) {
        state.safUri?.let { DocumentFile.fromTreeUri(context, Uri.parse(it))?.name ?: it }
    }

    fun fieldError(field: String): String? =
        state.issues.firstOrNull { it.field == field && it.severity == IssueSeverity.ERROR }?.message

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                if (state.isNew) "New profile" else "Edit profile",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = viewModel::save, enabled = !state.saving) { Text("Save") }
        }

        EditorField("Name", state.name, fieldError("name")) { v -> viewModel.edit { it.copy(name = v) } }
        if (!state.isNew) {
            Text("ID: ${state.id}", style = MaterialTheme.typography.bodySmall)
        }
        EditorField("Description", state.description, fieldError("description"), singleLine = false, minLines = 2) { v ->
            viewModel.edit { it.copy(description = v) }
        }
        EditorField("Category (optional)", state.category, fieldError("category")) { v ->
            viewModel.edit { it.copy(category = v) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Enabled", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(checked = state.enabled, onCheckedChange = { v -> viewModel.edit { it.copy(enabled = v) } })
        }

        Text("Script (shell)", style = MaterialTheme.typography.titleMedium)
        EditorField("Script file name", state.scriptFilename, fieldError("script_filename")) { v ->
            viewModel.edit { it.copy(scriptFilename = v) }
        }
        EditorField(
            "Script content", state.scriptContent, fieldError("script"),
            singleLine = false, minLines = 10, monospace = true
        ) { v -> viewModel.edit { it.copy(scriptContent = v) } }
        if (state.scriptContent.isBlank()) {
            TextButton(onClick = { viewModel.edit { it.copy(scriptContent = SHELL_TEMPLATE) } }) {
                Text("Insert shell template")
            }
        }

        Text("Execution settings", style = MaterialTheme.typography.titleMedium)
        EditorField(
            "Arguments (one per line)", state.argsText, fieldError("args"),
            singleLine = false, minLines = 2, monospace = true
        ) { v -> viewModel.edit { it.copy(argsText = v) } }
        EditorField(
            "Environment variables (KEY=VALUE per line)", state.envText, fieldError("env"),
            singleLine = false, minLines = 2, monospace = true
        ) { v -> viewModel.edit { it.copy(envText = v) } }

        Text("Working directory", style = MaterialTheme.typography.titleMedium)
        WorkingDirOption("App-private (default)", state.workingMode == WorkingDirMode.APP_PRIVATE) {
            viewModel.edit { it.copy(workingMode = WorkingDirMode.APP_PRIVATE, dirCheckMessage = null) }
        }
        WorkingDirOption("App external storage", state.workingMode == WorkingDirMode.APP_EXTERNAL) {
            viewModel.edit { it.copy(workingMode = WorkingDirMode.APP_EXTERNAL, dirCheckMessage = null) }
        }
        WorkingDirOption("Chosen folder (SAF)", state.workingMode == WorkingDirMode.SAF) {
            viewModel.edit { it.copy(workingMode = WorkingDirMode.SAF, dirCheckMessage = null) }
        }
        if (state.workingMode == WorkingDirMode.SAF) {
            Text(folderLabel ?: "No folder selected", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { folderPicker.launch(null) }) { Text("Choose folder") }
        } else {
            EditorField("Sub folder (optional)", state.subPath, fieldError("working_directory")) { v ->
                viewModel.edit { it.copy(subPath = v, dirCheckMessage = null) }
            }
        }
        OutlinedButton(onClick = viewModel::checkWorkingDirectory) { Text("Check folder") }
        state.dirCheckMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.dirCheckOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }

        Text("Variables (JSON)", style = MaterialTheme.typography.titleMedium)
        Text(
            "A JSON array of variable definitions. Save, then open the profile to see the generated form. Scripts read values from VAR_<name> environment variables.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        EditorField(
            "Variables", state.variablesText, fieldError("variables"),
            singleLine = false, minLines = 4, monospace = true
        ) { v -> viewModel.edit { it.copy(variablesText = v) } }
        if (state.variablesText.isBlank()) {
            TextButton(onClick = { viewModel.edit { it.copy(variablesText = VariableSamples.ALL_CONTROLS) } }) {
                Text("Insert example with all controls")
            }
        }

        IssueList(state.issues)
        Button(onClick = viewModel::save, enabled = !state.saving, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.saving) "Saving…" else "Save")
        }
        Text("", modifier = Modifier.padding(bottom = 16.dp))
    }
}

@Composable
private fun EditorField(
    label: String,
    value: String,
    error: String?,
    singleLine: Boolean = true,
    minLines: Int = 1,
    monospace: Boolean = false,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines,
        isError = error != null,
        supportingText = { error?.let { Text(it) } },
        textStyle = if (monospace) {
            LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        } else {
            LocalTextStyle.current
        },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun WorkingDirOption(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun IssueList(issues: List<ValidationIssue>) {
    if (issues.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Please check:", style = MaterialTheme.typography.titleSmall)
        issues.forEach { issue ->
            Text(
                (if (issue.severity == IssueSeverity.ERROR) "Error: " else "Warning: ") + issue.message,
                style = MaterialTheme.typography.bodySmall,
                color = if (issue.severity == IssueSeverity.ERROR) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
