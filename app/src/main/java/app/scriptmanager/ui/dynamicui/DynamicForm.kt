package app.scriptmanager.ui.dynamicui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import app.scriptmanager.domain.variables.ControlType
import app.scriptmanager.domain.variables.FormEngine
import app.scriptmanager.domain.variables.Numbers
import app.scriptmanager.domain.variables.VariableDef
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Renders the generated form: sections, labels, controls, inline errors, conditional visibility. */
@Composable
fun DynamicForm(
    defs: List<VariableDef>,
    values: Map<String, String>,
    errors: Map<String, String>,
    onValueChange: (String, String) -> Unit,
    onButton: (VariableDef) -> Unit,
    modifier: Modifier = Modifier
) {
    val states = remember(defs, values) { FormEngine.evaluate(defs, values) }
    val sections = remember(defs) { FormEngine.layout(defs) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        sections.forEach { section ->
            val visible = section.variables.filter { states[it.name]?.visible == true }
            if (visible.isEmpty()) return@forEach
            section.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            visible.forEach { def ->
                VariableControl(
                    def = def,
                    value = values[def.name] ?: FormEngine.defaultValue(def),
                    enabled = states[def.name]?.enabled == true,
                    error = errors[def.name],
                    onChange = { onValueChange(def.name, it) },
                    onButton = { onButton(def) }
                )
            }
        }
    }
}

@Composable
fun VariableControl(
    def: VariableDef,
    value: String,
    enabled: Boolean,
    error: String?,
    onChange: (String) -> Unit,
    onButton: () -> Unit
) {
    when (def.control) {
        ControlType.TEXT -> TextControl(def, value, enabled, error, onChange)
        ControlType.MULTILINE -> TextControl(def, value, enabled, error, onChange, singleLine = false, minLines = 3)
        ControlType.PASSWORD -> TextControl(def, value, enabled, error, onChange, mask = true)
        ControlType.SECRET -> TextControl(def, value, enabled, error, onChange, mask = true, mono = true)
        ControlType.NUMBER -> TextControl(def, value, enabled, error, onChange, keyboard = KeyboardType.Number, allowed = "-0123456789")
        ControlType.DECIMAL -> TextControl(def, value, enabled, error, onChange, keyboard = KeyboardType.Decimal, allowed = "-0123456789.")
        ControlType.DROPDOWN -> DropdownControl(def, value, enabled, error, onChange)
        ControlType.RADIO -> RadioControl(def, value, enabled, error, onChange)
        ControlType.CHECKBOX -> BooleanControl(def, value, enabled, error, onChange, asSwitch = false)
        ControlType.SWITCH -> BooleanControl(def, value, enabled, error, onChange, asSwitch = true)
        ControlType.SLIDER -> SliderControl(def, value, enabled, error, onChange)
        ControlType.RANGE_SLIDER -> RangeSliderControl(def, value, enabled, error, onChange)
        ControlType.FILE_PICKER -> PickerControl(def, value, enabled, error, onChange, folder = false)
        ControlType.FOLDER_PICKER -> PickerControl(def, value, enabled, error, onChange, folder = true)
        ControlType.DATE_PICKER -> DateControl(def, value, enabled, error, onChange)
        ControlType.TIME_PICKER -> TimeControl(def, value, enabled, error, onChange)
        ControlType.COLOR_PICKER -> ColorControl(def, value, enabled, error, onChange)
        ControlType.BUTTON -> ButtonControl(def, enabled, onButton)
        ControlType.READ_ONLY -> ReadOnlyControl(def)
        ControlType.INFO -> InfoControl(def)
        ControlType.MULTI_SELECT -> MultiSelectControl(def, value, enabled, error, onChange)
        ControlType.SEGMENTED -> SegmentedControl(def, value, enabled, error, onChange)
    }
}

private fun title(def: VariableDef): String = if (def.required) def.label + " *" else def.label

@Composable
private fun FieldFrame(def: VariableDef, error: String?, showTitle: Boolean = true, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        if (showTitle) Text(title(def), style = MaterialTheme.typography.bodyLarge)
        def.description?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

private fun formatNumber(def: VariableDef, number: Double): String {
    val text = def.format?.let { pattern -> runCatching { String.format(Locale.ROOT, pattern, number) }.getOrNull() }
        ?: Numbers.canonical(number)
    return (def.prefix.orEmpty()) + text + (def.suffix.orEmpty())
}

@Composable
private fun TextControl(
    def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit,
    singleLine: Boolean = true, minLines: Int = 1, mask: Boolean = false, mono: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text, allowed: String? = null
) {
    var reveal by remember { mutableStateOf(false) }
    val support = error ?: def.description.orEmpty().ifEmpty { if (def.control == ControlType.SECRET) "Never saved on this device." else "" }
    val placeholderText: String? = def.placeholder
    val prefixText: String? = def.prefix
    val suffixText: String? = def.suffix
    val placeholderSlot: (@Composable () -> Unit)? = if (placeholderText != null) {
        { Text(placeholderText) }
    } else null
    val prefixSlot: (@Composable () -> Unit)? = if (prefixText != null) {
        { Text(prefixText) }
    } else null
    val suffixSlot: (@Composable () -> Unit)? = if (suffixText != null) {
        { Text(suffixText) }
    } else null
    val supportSlot: (@Composable () -> Unit)? = if (support.isNotEmpty()) {
        { Text(support) }
    } else null
    val trailingSlot: (@Composable () -> Unit)? = if (mask) {
        { TextButton(onClick = { reveal = !reveal }) { Text(if (reveal) "Hide" else "Show") } }
    } else null
    val textStyle: TextStyle = if (mono) {
        MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
    } else {
        MaterialTheme.typography.bodyLarge
    }
    val transformation: VisualTransformation =
        if (mask && !reveal) PasswordVisualTransformation() else VisualTransformation.None

    OutlinedTextField(
        value = value,
        // The explicit String type selects the String overload of OutlinedTextField.
        onValueChange = { text: String ->
            onChange(if (allowed == null) text else text.filter { ch: Char -> ch in allowed })
        },
        label = { Text(title(def)) },
        placeholder = placeholderSlot,
        prefix = prefixSlot,
        suffix = suffixSlot,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines,
        enabled = enabled,
        isError = error != null,
        supportingText = supportSlot,
        visualTransformation = transformation,
        keyboardOptions = KeyboardOptions(keyboardType = if (mask) KeyboardType.Password else keyboard),
        textStyle = textStyle,
        trailingIcon = trailingSlot,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun DropdownControl(def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    FieldFrame(def, error) {
        Box {
            OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(def.options.firstOrNull { it.value == value }?.label ?: (def.placeholder ?: "Select…"))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                def.options.forEach { option ->
                    DropdownMenuItem(text = { Text(option.label) }, onClick = { onChange(option.value); open = false })
                }
            }
        }
    }
}

@Composable
private fun RadioControl(def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit) {
    FieldFrame(def, error) {
        def.options.forEach { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = option.value == value, enabled = enabled, role = Role.RadioButton) { onChange(option.value) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = option.value == value, onClick = null, enabled = enabled)
                Text(option.label, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun BooleanControl(
    def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit, asSwitch: Boolean
) {
    val checked = value == "true"
    FieldFrame(def, error, showTitle = false) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(title(def), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (asSwitch) Switch(checked = checked, onCheckedChange = { onChange(it.toString()) }, enabled = enabled)
            else Checkbox(checked = checked, onCheckedChange = { onChange(it.toString()) }, enabled = enabled)
        }
    }
}

private fun sliderSteps(def: VariableDef): Int {
    val min = def.min ?: return 0
    val max = def.max ?: return 0
    val step = def.step ?: return 0
    return (((max - min) / step).let { Math.round(it).toInt() } - 1).coerceAtLeast(0)
}

@Composable
private fun SliderControl(def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit) {
    val min = (def.min ?: 0.0).toFloat()
    val max = (def.max ?: 1.0).toFloat()
    val current = (value.toDoubleOrNull() ?: min.toDouble()).toFloat().coerceIn(min, max)
    FieldFrame(def, error) {
        Slider(
            value = current,
            onValueChange = { onChange(Numbers.canonical(it.toDouble())) },
            valueRange = min..max,
            steps = sliderSteps(def),
            enabled = enabled
        )
        Text(formatNumber(def, current.toDouble()), style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangeSliderControl(def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit) {
    val min = (def.min ?: 0.0).toFloat()
    val max = (def.max ?: 1.0).toFloat()
    val parts = value.split(',')
    val lo = (parts.getOrNull(0)?.toDoubleOrNull() ?: min.toDouble()).toFloat().coerceIn(min, max)
    val hi = (parts.getOrNull(1)?.toDoubleOrNull() ?: max.toDouble()).toFloat().coerceIn(min, max)
    FieldFrame(def, error) {
        RangeSlider(
            value = minOf(lo, hi)..maxOf(lo, hi),
            onValueChange = { range ->
                onChange(Numbers.canonical(range.start.toDouble()) + "," + Numbers.canonical(range.endInclusive.toDouble()))
            },
            valueRange = min..max,
            steps = sliderSteps(def),
            enabled = enabled
        )
        Text(
            formatNumber(def, lo.toDouble()) + " – " + formatNumber(def, hi.toDouble()),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun PickerControl(
    def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit, folder: Boolean
) {
    val context = LocalContext.current
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    fun accept(uri: Uri?) {
        if (uri == null) return
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        onChange(uri.toString())
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { accept(it) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { accept(it) }
    val label = remember(value) {
        if (value.isBlank()) null else {
            val uri = Uri.parse(value)
            (if (folder) DocumentFile.fromTreeUri(context, uri) else DocumentFile.fromSingleUri(context, uri))?.name ?: value
        }
    }
    FieldFrame(def, error) {
        Text(label ?: "Nothing selected", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { if (folder) folderPicker.launch(null) else filePicker.launch(arrayOf("*/*")) },
                enabled = enabled
            ) { Text(if (folder) "Choose folder" else "Choose file") }
            if (value.isNotBlank()) TextButton(onClick = { onChange("") }, enabled = enabled) { Text("Clear") }
        }
    }
}

private fun dateToMillis(value: String): Long? {
    val parts = value.split('-')
    if (parts.size != 3) return null
    val y = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    val d = parts[2].toIntOrNull() ?: return null
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(y, m - 1, d)
    }.timeInMillis
}

private fun millisToDate(millis: Long): String {
    val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }
    return String.format(Locale.ROOT, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateControl(def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    FieldFrame(def, error) {
        OutlinedButton(onClick = { show = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(value.ifBlank { "Select date" })
        }
    }
    if (show) {
        val state = rememberDatePickerState(initialSelectedDateMillis = dateToMillis(value))
        DatePickerDialog(
            onDismissRequest = { show = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(millisToDate(it)) }
                    show = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { show = false }) { Text("Cancel") } }
        ) { DatePicker(state = state) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeControl(def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    FieldFrame(def, error) {
        OutlinedButton(onClick = { show = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(value.ifBlank { "Select time" })
        }
    }
    if (show) {
        val parts = value.split(':')
        val state = rememberTimePickerState(
            initialHour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 0,
            initialMinute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = { show = false },
            confirmButton = {
                TextButton(onClick = {
                    onChange(String.format(Locale.ROOT, "%02d:%02d", state.hour, state.minute))
                    show = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { show = false }) { Text("Cancel") } },
            text = { TimePicker(state = state) }
        )
    }
}

private val COLOR_PRESETS = listOf(
    "#1B6EF3", "#D32F2F", "#F57C00", "#FBC02D", "#388E3C", "#00897B",
    "#0288D1", "#7B1FA2", "#C2185B", "#5D4037", "#455A64", "#000000"
)

private fun parseColor(hex: String): Color? =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()

@Composable
private fun ColorControl(def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit) {
    FieldFrame(def, error) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            COLOR_PRESETS.forEach { hex ->
                val selected = hex.equals(value, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(parseColor(hex) ?: Color.Gray, CircleShape)
                        .clickable(enabled = enabled, role = Role.Button) { onChange(hex) }
                        .semantics { contentDescription = "Color $hex" + if (selected) ", selected" else "" },
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) Text("✓", color = Color.White)
                }
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(it.trim()) },
            label = { Text("Hex color") },
            singleLine = true,
            enabled = enabled,
            isError = error != null,
            leadingIcon = parseColor(value)?.let { c ->
                @Composable { Box(Modifier.size(20.dp).background(c, CircleShape)) }
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ButtonControl(def: VariableDef, enabled: Boolean, onButton: () -> Unit) {
    FieldFrame(def, null, showTitle = false) {
        Button(onClick = onButton, enabled = enabled) { Text(def.label) }
    }
}

@Composable
private fun ReadOnlyControl(def: VariableDef) {
    OutlinedTextField(
        value = def.defaultValue.orEmpty(),
        onValueChange = {},
        readOnly = true,
        label = { Text(def.label) },
        supportingText = def.description?.takeIf { it.isNotBlank() }?.let { d -> @Composable { Text(d) } },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun InfoControl(def: VariableDef) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(def.label, style = MaterialTheme.typography.titleSmall)
            Text(def.defaultValue ?: def.description.orEmpty(), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun MultiSelectControl(def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit) {
    val selected = value.split(',').filter { it.isNotBlank() }.toSet()
    FieldFrame(def, error) {
        def.options.forEach { option ->
            val isOn = option.value in selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = isOn, enabled = enabled, role = Role.Checkbox) {
                        val next = if (isOn) selected - option.value else selected + option.value
                        onChange(def.options.map { it.value }.filter { it in next }.joinToString(","))
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = isOn, onCheckedChange = null, enabled = enabled)
                Text(option.label, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun SegmentedControl(def: VariableDef, value: String, enabled: Boolean, error: String?, onChange: (String) -> Unit) {
    FieldFrame(def, error) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            def.options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = option.value == value,
                    onClick = { onChange(option.value) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(index, def.options.size)
                ) { Text(option.label, maxLines = 1) }
            }
        }
    }
}
