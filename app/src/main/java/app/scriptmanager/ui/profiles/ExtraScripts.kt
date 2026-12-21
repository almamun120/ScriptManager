package app.scriptmanager.ui.profiles

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.scriptmanager.domain.profile.ProfileRules
import java.io.File

/** More script files next to the main one. Changes are saved at once. */
@Composable
fun ExtraScripts(directory: File, mainName: String) {
    fun list() = directory.listFiles().orEmpty()
        .filter { it.isFile && it.name != mainName && !it.name.startsWith(".") }
        .map { it.name }.sorted()
    var files by remember { mutableStateOf(list()) }
    var open by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    Text("Extra scripts", style = MaterialTheme.typography.titleMedium)
    Text("Run one from the main script: bash \"\$SCRIPTS/name.sh\"", style = MaterialTheme.typography.bodySmall)
    files.forEach { file ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(file, Modifier.weight(1f))
            TextButton(onClick = {
                name = file; content = File(directory, file).readText(); error = ""; open = file
            }) { Text("Edit") }
            TextButton(onClick = { File(directory, file).delete(); files = list() }) { Text("Delete") }
        }
    }
    Button(onClick = { name = ""; content = ""; error = ""; open = "" }) { Text("Add script") }

    val current = open ?: return
    AlertDialog(
        onDismissRequest = {},
        title = { Text(if (current.isEmpty()) "Add script" else current) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current.isEmpty()) {
                    OutlinedTextField(name, { name = it.trim() }, label = { Text("File name") }, singleLine = true)
                }
                OutlinedTextField(content, { content = it }, label = { Text("Content") }, minLines = 8)
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (!ProfileRules.FILENAME_REGEX.matches(name) || name.startsWith(".")) {
                    error = "This file name is not allowed."
                } else if (current.isEmpty() && File(directory, name).exists()) {
                    error = "A file with this name already exists."
                } else {
                    directory.mkdirs()
                    File(directory, name).writeText(content.replace("\r\n", "\n"))
                    files = list()
                    open = null
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { open = null }) { Text("Cancel") } }
    )
}
