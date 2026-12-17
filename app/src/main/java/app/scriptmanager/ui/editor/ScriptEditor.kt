package app.scriptmanager.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.scriptmanager.domain.script.ScriptIssue
import app.scriptmanager.domain.script.ScriptTemplates
import app.scriptmanager.domain.script.ShellSyntax
import app.scriptmanager.domain.script.ShellTokenKind
import app.scriptmanager.domain.script.ShellValidator
import app.scriptmanager.domain.script.TextSearch
import java.io.IOException

private const val MAX_IMPORT_BYTES = 1_000_000
private val EDITOR_TEXT = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp)

/** Reads at most [max] bytes; returns null when the stream has more. */
private fun readLimited(input: java.io.InputStream, max: Int): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val chunk = ByteArray(8_192)
    var total = 0
    while (true) {
        val read = input.read(chunk)
        if (read < 0) break
        total += read
        if (total > max) return null
        out.write(chunk, 0, read)
    }
    return out.toByteArray()
}

private class ShellHighlighter(
    private val dark: Boolean,
    private val query: String,
    private val ignoreCase: Boolean
) : VisualTransformation {
    private val keyword = if (dark) Color(0xFFC678DD) else Color(0xFF7B1FA2)
    private val string = if (dark) Color(0xFF98C379) else Color(0xFF2E7D32)
    private val comment = if (dark) Color(0xFF8B929E) else Color(0xFF757575)
    private val variable = if (dark) Color(0xFF61AFEF) else Color(0xFF1565C0)
    private val match = Color(0x66FFEB3B)

    override fun filter(text: AnnotatedString): TransformedText {
        val source = text.text
        val styled = buildAnnotatedString {
            append(source)
            ShellSyntax.scan(source).tokens.forEach { token ->
                val style = when (token.kind) {
                    ShellTokenKind.KEYWORD -> SpanStyle(color = keyword)
                    ShellTokenKind.STRING -> SpanStyle(color = string)
                    ShellTokenKind.COMMENT -> SpanStyle(color = comment, fontStyle = FontStyle.Italic)
                    ShellTokenKind.VARIABLE -> SpanStyle(color = variable)
                }
                addStyle(style, token.start, token.end)
            }
            TextSearch.findAll(source, query, ignoreCase).forEach { range ->
                addStyle(SpanStyle(background = match), range.first, range.last + 1)
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }
}

/**
 * Script editor: line numbers, shell syntax highlighting, find and replace, templates,
 * import/export of script files and live validation. It does not scroll vertically on its own,
 * so it can sit inside a scrolling screen.
 */
@Composable
fun ScriptEditor(
    value: String,
    onValueChange: (String) -> Unit,
    fileName: String,
    errorText: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    // Content changed from outside (template, import): take it over, keep the cursor otherwise.
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length.coerceAtMost(field.selection.end)))

    var findOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var ignoreCase by remember { mutableStateOf(true) }
    var templateMenu by remember { mutableStateOf(false) }
    var pendingTemplate by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }

    val highlighter = remember(dark, query, ignoreCase, findOpen) {
        ShellHighlighter(dark, if (findOpen) query else "", ignoreCase)
    }
    val issues: List<ScriptIssue> by remember { derivedStateOf { ShellValidator.validate(field.text) } }
    val matchCount by remember { derivedStateOf { if (findOpen) TextSearch.findAll(field.text, query, ignoreCase).size else 0 } }

    fun update(newText: String, selection: TextRange = TextRange(newText.length)) {
        field = TextFieldValue(newText, selection)
        onValueChange(newText)
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val stream = context.contentResolver.openInputStream(uri)
            val bytes = stream?.use { readLimited(it, MAX_IMPORT_BYTES) }
            when {
                stream == null -> message = "Could not open the file."
                bytes == null -> message = "The file is larger than 1 MB."
                else -> {
                    update(bytes.toString(Charsets.UTF_8).replace("\r\n", "\n"))
                    message = "Script imported. It was not run."
                }
            }
        } catch (e: IOException) {
            message = "Import failed: ${e.message}"
        } catch (e: SecurityException) {
            message = "Import failed: no permission to read the file."
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-shellscript")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(field.text.toByteArray(Charsets.UTF_8)) }
                ?: run { message = "Could not open the destination."; return@rememberLauncherForActivityResult }
            message = "Script exported."
        } catch (e: IOException) {
            message = "Export failed: ${e.message}"
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box {
                OutlinedButton(onClick = { templateMenu = true }) { Text("Templates") }
                DropdownMenu(expanded = templateMenu, onDismissRequest = { templateMenu = false }) {
                    ScriptTemplates.all.forEach { template ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(template.name)
                                    Text(template.description, style = MaterialTheme.typography.bodySmall)
                                }
                            },
                            onClick = {
                                templateMenu = false
                                if (field.text.isBlank()) update(template.content) else pendingTemplate = template.content
                            }
                        )
                    }
                }
            }
            OutlinedButton(onClick = { findOpen = !findOpen }) { Text(if (findOpen) "Hide find" else "Find") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("Import file") }
            TextButton(onClick = { exportLauncher.launch(fileName.ifBlank { "script.sh" }) }) { Text("Export file") }
        }

        if (findOpen) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, label = { Text("Find") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = replacement, onValueChange = { replacement = it }, label = { Text("Replace with") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = !ignoreCase, onClick = { ignoreCase = !ignoreCase }, label = { Text("Match case") })
                Text(
                    if (query.isEmpty()) "" else "$matchCount match(es)",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = {
                    val next = TextSearch.findNext(field.text, query, ignoreCase, field.selection.max)
                    if (next == null) message = "No match." else {
                        field = field.copy(selection = TextRange(next.first, next.last + 1))
                        focus.requestFocus()
                    }
                }) { Text("Next") }
                TextButton(onClick = {
                    val selected = field.selection
                    val current = TextSearch.findNext(field.text, query, ignoreCase, selected.min)
                    if (current == null) message = "No match." else {
                        val replaced = TextSearch.replaceRange(field.text, current, replacement)
                        update(replaced, TextRange(current.first + replacement.length))
                    }
                }) { Text("Replace") }
                TextButton(onClick = {
                    val result = TextSearch.replaceAll(field.text, query, replacement, ignoreCase)
                    if (result.count > 0) update(result.text, TextRange(0))
                    message = "${result.count} replaced."
                }) { Text("Replace all") }
            }
        }

        val lineCount = field.text.count { it == '\n' } + 1
        val gutterWidth = (lineCount.toString().length * 9 + 16).dp
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 240.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                .padding(vertical = 8.dp)
        ) {
            Text(
                text = (1..lineCount).joinToString("\n"),
                style = EDITOR_TEXT,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.width(gutterWidth).padding(end = 6.dp)
            )
            Box(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 6.dp, end = 8.dp)) {
                BasicTextField(
                    value = field,
                    onValueChange = { new ->
                        val textChanged = new.text != field.text
                        field = new
                        if (textChanged) onValueChange(new.text)
                    },
                    textStyle = EDITOR_TEXT.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    visualTransformation = highlighter,
                    modifier = Modifier.widthIn(min = 240.dp).focusRequester(focus)
                )
            }
        }
        errorText?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

        if (issues.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                issues.take(8).forEach { issue ->
                    Text(
                        (if (issue.isError) "Error" else "Warning") + " (line ${issue.line}): ${issue.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (issue.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (issues.size > 8) Text("… and ${issues.size - 8} more", style = MaterialTheme.typography.bodySmall)
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }

    pendingTemplate?.let { content ->
        AlertDialog(
            onDismissRequest = { pendingTemplate = null },
            title = { Text("Replace the script?") },
            text = { Text("The current script content is replaced by the template.") },
            confirmButton = {
                TextButton(onClick = {
                    update(content)
                    pendingTemplate = null
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { pendingTemplate = null }) { Text("Cancel") } }
        )
    }
    LaunchedEffect(message) {
        if (message != null) {
            kotlinx.coroutines.delay(4_000)
            message = null
        }
    }
}
