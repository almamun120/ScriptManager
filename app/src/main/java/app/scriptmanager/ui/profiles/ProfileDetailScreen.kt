package app.scriptmanager.ui.profiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.scriptmanager.ScriptManagerApp
import app.scriptmanager.domain.model.ExecutionState
import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.ui.components.EmptyState
import app.scriptmanager.ui.components.LiveOutput
import app.scriptmanager.ui.components.RunControls
import app.scriptmanager.ui.components.StateChip
import app.scriptmanager.ui.dynamicui.DynamicForm

@Composable
fun ProfileDetailScreen(profileId: String, onEdit: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as ScriptManagerApp
    val viewModel: ProfileDetailViewModel = viewModel(
        key = "profile-detail-$profileId",
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ProfileDetailViewModel(profileId, app.container.profileRepository, app.container.scriptEngine) as T
        }
    )
    val state by viewModel.state.collectAsStateWithLifecycle()

    if (state.loading) {
        Text("Loading…", modifier = Modifier.padding(16.dp))
        return
    }
    val profile = state.profile
    if (state.notFound || profile == null) {
        Column(Modifier.fillMaxSize()) {
            EmptyState("Profile not found", "It may have been deleted.")
            TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Back") }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(profile.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onEdit) { Text("Edit") }
        }
        if (profile.description.isNotBlank()) Text(profile.description, style = MaterialTheme.typography.bodyMedium)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val dir = when (profile.workingDir.mode) {
                    WorkingDirMode.APP_PRIVATE -> "App-private folder"
                    WorkingDirMode.APP_EXTERNAL -> "App external folder"
                    WorkingDirMode.SAF -> "Chosen folder (SAF)"
                } + (profile.workingDir.subPath?.let { " / $it" } ?: "")
                Text("Script: ${profile.scriptFilename} (${profile.scriptType})", style = MaterialTheme.typography.bodyMedium)
                Text("Working directory: $dir", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${profile.args.size} arguments, ${profile.env.size} environment variables",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        val runState = state.run?.state ?: ExecutionState.IDLE
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StateChip(runState)
            state.run?.let { run ->
                val details = listOfNotNull(
                    run.pid?.let { "pid $it" },
                    run.exitCode?.let { "exit code $it" }
                ).joinToString(" · ")
                if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall)
            }
        }
        RunControls(
            state = runState,
            profileEnabled = profile.enabled,
            onPlay = viewModel::play,
            onPush = viewModel::push,
            onEnd = viewModel::end
        )
        state.run?.message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("Output", style = MaterialTheme.typography.titleMedium)
        LiveOutput(state.output)

        state.variableIssues.forEach { issue ->
            Text(
                (if (issue.severity == IssueSeverity.ERROR) "Error: " else "Warning: ") + issue.message,
                style = MaterialTheme.typography.bodySmall,
                color = if (issue.severity == IssueSeverity.ERROR) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface
            )
        }

        if (state.defs.isEmpty()) {
            Text(
                if (state.variableIssues.any { it.severity == IssueSeverity.ERROR }) "Fix the variable definitions in the editor to see the form."
                else "This profile has no variables.",
                style = MaterialTheme.typography.bodyMedium
            )
        } else {
            Text("Inputs", style = MaterialTheme.typography.titleLarge)
            DynamicForm(
                defs = state.defs,
                values = state.values,
                errors = state.errors,
                onValueChange = viewModel::setValue,
                onButton = viewModel::pressButton
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = viewModel::validate) { Text("Validate inputs") }
                OutlinedButton(onClick = viewModel::resetAll) { Text("Reset all") }
            }
            OutlinedButton(onClick = viewModel::toggleEnvironmentPreview) {
                Text(if (state.environmentPreview == null) "Show script environment" else "Hide script environment")
            }
            state.message?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            state.environmentPreview?.let { lines ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Environment passed to the script (secrets masked):", style = MaterialTheme.typography.labelMedium)
                        if (lines.isEmpty()) Text("(empty)", style = MaterialTheme.typography.bodySmall)
                        lines.forEach {
                            Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                        }
                    }
                }
            }
        }
        Text("", modifier = Modifier.padding(bottom = 16.dp))
    }
}
