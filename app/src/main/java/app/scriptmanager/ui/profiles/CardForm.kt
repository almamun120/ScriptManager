package app.scriptmanager.ui.profiles

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.scriptmanager.ScriptManagerApp
import app.scriptmanager.domain.variables.FormEngine
import app.scriptmanager.domain.variables.VariableDef
import app.scriptmanager.domain.variables.VariableParser
import app.scriptmanager.ui.dynamicui.DynamicForm
import kotlinx.coroutines.delay

/** The profile's input form inside its card. [onValues] hands the current values to Play. */
@Composable
fun CardForm(profileId: String, version: Any, onValues: (Map<String, String>) -> Unit) {
    val app = LocalContext.current.applicationContext as ScriptManagerApp
    val repository = app.container.profileRepository
    var defs by remember { mutableStateOf<List<VariableDef>?>(null) }
    var values by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var changed by remember { mutableStateOf(false) }

    // A hidden form must not hand old values to Play.
    DisposableEffect(profileId) { onDispose { onValues(emptyMap()) } }

    LaunchedEffect(profileId, version) {
        val profile = repository.load(profileId) ?: return@LaunchedEffect
        val parsed = VariableParser.parse(profile.variables)
        val list = if (parsed.hasErrors) emptyList() else parsed.defs
        values = FormEngine.initialValues(list, repository.loadValues(profileId))
        defs = list
        onValues(values)
    }
    // Saved shortly after the last change. Passwords are never saved.
    LaunchedEffect(values) {
        if (!changed) return@LaunchedEffect
        delay(250)
        val secrets = defs.orEmpty().filter { it.isSecret }.map { it.name }.toSet()
        repository.saveValues(profileId, values.filterKeys { it !in secrets })
    }
    fun update(next: Map<String, String>) {
        changed = true
        values = next
        onValues(next)
    }

    val list = defs ?: return
    val padding = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
    if (list.isEmpty()) {
        Text("This profile has no usable variables.", padding, style = MaterialTheme.typography.bodySmall)
    } else {
        DynamicForm(
            defs = list,
            values = values,
            errors = emptyMap(),
            onValueChange = { name, value -> update(values + (name to value)) },
            onButton = { def -> def.action?.let { update(FormEngine.applyButton(list, values, it)) } },
            modifier = padding
        )
    }
}
