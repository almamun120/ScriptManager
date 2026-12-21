package app.scriptmanager.ui.profiles

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.scriptmanager.domain.variables.ControlType
import org.json.JSONArray
import org.json.JSONObject

private val TYPES = listOf(
    "text", "multiline", "password", "number", "switch", "dropdown",
    "radio", "multi_select", "slider", "file_picker", "folder_picker"
)

/** Add, edit and delete variables with a dialog. The result is the same JSON the profile already stores. */
@Composable
fun VariableListEditor(json: String, onChange: (String) -> Unit) {
    val items = runCatching {
        val array = JSONArray(json.ifBlank { "[]" })
        List(array.length()) { array.getJSONObject(it) }
    }.getOrNull()
    if (items == null) {
        Text("The JSON has an error. Fix it below first.", color = MaterialTheme.colorScheme.error)
        return
    }
    // -1 adds a new variable, null means the dialog is closed
    var editing by remember { mutableStateOf<Int?>(null) }
    fun save(list: List<JSONObject>) = onChange(JSONArray(list).toString(2))

    items.forEachIndexed { index, item ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${item.optString("name")} (${item.optString("type")})", Modifier.weight(1f))
            TextButton(onClick = { editing = index }) { Text("Edit") }
            TextButton(onClick = { save(items.filterIndexed { i, _ -> i != index }) }) { Text("Delete") }
        }
    }
    Button(onClick = { editing = -1 }) { Text("Add variable") }

    editing?.let { index ->
        VariableDialog(
            original = items.getOrNull(index),
            taken = items.filterIndexed { i, _ -> i != index }.map { it.optString("name") },
            onDismiss = { editing = null },
            onSave = { result ->
                save(if (index < 0) items + result else items.mapIndexed { i, old -> if (i == index) result else old })
                editing = null
            }
        )
    }
}

@Composable
private fun VariableDialog(original: JSONObject?, taken: List<String>, onDismiss: () -> Unit, onSave: (JSONObject) -> Unit) {
    fun text(key: String) = original?.opt(key)?.toString().orEmpty()
    var name by remember { mutableStateOf(text("name")) }
    var label by remember { mutableStateOf(text("label")) }
    var type by remember { mutableStateOf(text("type").ifEmpty { "text" }) }
    var default by remember {
        val value = original?.opt("default")
        mutableStateOf(if (value is JSONArray) List(value.length()) { value.optString(it) }.joinToString(",") else text("default"))
    }
    var required by remember { mutableStateOf(original?.optBoolean("required") ?: false) }
    var options by remember {
        val array = original?.optJSONArray("options")
        mutableStateOf(List(array?.length() ?: 0) { i ->
            val o = array!!.optJSONObject(i)
            if (o == null) array.optString(i) else "${o.optString("label", o.optString("value"))}=${o.optString("value")}"
        }.joinToString("\n"))
    }
    var min by remember { mutableStateOf(text("min")) }
    var max by remember { mutableStateOf(text("max")) }
    var menu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val hasOptions = ControlType.fromJson(type)?.hasOptions == true
    val numeric = ControlType.fromJson(type)?.isNumeric == true

    @Composable
    fun field(title: String, value: String, lines: Int = 1, set: (String) -> Unit) = OutlinedTextField(
        value = value, onValueChange = set, label = { Text(title) },
        singleLine = lines == 1, minLines = lines, modifier = Modifier.fillMaxWidth()
    )

    fun build() {
        if (!name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
            error = "Name: letters, numbers and underscore only; it cannot start with a number."
            return
        }
        if (name in taken) { error = "This name is already used."; return }
        if (hasOptions && options.isBlank()) { error = "Add at least one option."; return }
        val result = JSONObject(original?.toString() ?: "{}")
        result.put("name", name).put("type", type).put("label", label.ifBlank { name }).put("required", required)
        if (hasOptions) {
            result.put("options", JSONArray(options.lines().filter { it.isNotBlank() }.map { line ->
                val title = line.substringBefore('=').trim()
                JSONObject().put("label", title).put("value", if ('=' in line) line.substringAfter('=').trim() else title)
            }))
        } else result.remove("options")
        for ((key, value) in listOf("min" to min, "max" to max)) {
            val number = value.toDoubleOrNull()
            if (numeric && number != null) result.put(key, number) else result.remove(key)
        }
        val value: Any? = when {
            default.isEmpty() -> null
            type == "switch" -> default == "true"
            type == "multi_select" -> JSONArray(default.split(',').map { it.trim() })
            numeric -> default.toDoubleOrNull()?.let { if (it % 1.0 == 0.0) it.toLong() else it }
            else -> default
        }
        if (value == null) result.remove("default") else result.put("default", value)
        onSave(result)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (original == null) "Add variable" else "Edit variable") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                field("Name (used as {{NAME}})", name) { name = it.trim() }
                field("Label", label) { label = it }
                Box {
                    OutlinedButton(onClick = { menu = true }) { Text("Type: $type") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        TYPES.forEach { item ->
                            DropdownMenuItem(text = { Text(item) }, onClick = { type = item; default = ""; menu = false })
                        }
                    }
                }
                if (type == "switch") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = default == "true", onCheckedChange = { default = it.toString() })
                        Text("On by default")
                    }
                } else if (type != "password") {
                    field("Default value", default) { default = it }
                }
                if (hasOptions) field("Options, one per line (Label=value)", options, 3) { options = it }
                if (numeric) {
                    field("Minimum", min) { min = it }
                    field("Maximum", max) { max = it }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = required, onCheckedChange = { required = it })
                    Text("Required")
                }
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { build() }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
