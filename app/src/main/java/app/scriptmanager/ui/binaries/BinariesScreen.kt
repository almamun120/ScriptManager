package app.scriptmanager.ui.binaries

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.scriptmanager.data.execution.TermuxProcess
import app.scriptmanager.domain.execution.SecretMasker
import app.scriptmanager.ui.components.SectionCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private class Tool(val name: String, val install: String)

private val TOOLS = listOf(
    Tool("yt-dlp", "pkg install -y python && pip install -U yt-dlp"),
    Tool("ffmpeg", "pkg install -y ffmpeg"),
    Tool("ffprobe", "pkg install -y ffmpeg"),
    Tool("aria2c", "pkg install -y aria2"),
    Tool("python3", "pkg install -y python"),
    Tool("busybox", "pkg install -y busybox")
)

/** Runs a short script in Termux and returns its exit code and output lines. */
private suspend fun termux(script: String): Pair<Int, List<String>> = withContext(Dispatchers.IO) {
    val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
    val process = TermuxProcess.start(script, emptyList(), emptyMap(), SecretMasker(emptyList())) { lines.add(it.text) }
    process.awaitExit() to lines.toList()
}

@Composable
fun BinariesScreen() {
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf<Set<String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun run(install: Tool? = null) {
        scope.launch {
            busy = true
            message = if (install == null) "Checking Termux…" else "Installing ${install.name}…"
            try {
                val result = install?.let { termux(it.install) }
                val names = TOOLS.joinToString(" ") { it.name }
                installed = termux("for t in $names; do command -v \$t >/dev/null && echo \$t; done; true").second.toSet()
                message = if (result != null && result.first != 0) {
                    "Install failed:\n" + result.second.takeLast(5).joinToString("\n")
                } else ""
            } catch (e: IOException) {
                message = e.message ?: "Could not reach Termux."
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { run() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Termux tools", style = MaterialTheme.typography.headlineMedium)
        Button(onClick = { run() }, enabled = !busy) { Text("Refresh") }
        if (message.isNotEmpty()) Text(message)
        TOOLS.forEach { tool ->
            SectionCard(tool.name) {
                val found = installed?.contains(tool.name)
                Text(when (found) { true -> "Installed"; false -> "Not installed"; null -> "Unknown" })
                if (found == false) Button(onClick = { run(tool) }, enabled = !busy) { Text("Install") }
            }
        }
    }
}
