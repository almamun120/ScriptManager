package app.scriptmanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.scriptmanager.core.util.TimeFormat
import app.scriptmanager.domain.execution.ExecutionStateMachine
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.LogStream
import app.scriptmanager.domain.model.ExecutionState

@Composable
fun StateChip(state: ExecutionState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (background, foreground) = when (state) {
        ExecutionState.RUNNING -> scheme.primary to scheme.onPrimary
        ExecutionState.STARTING, ExecutionState.STOPPING -> scheme.primaryContainer to scheme.onPrimaryContainer
        ExecutionState.PAUSED -> scheme.tertiary to scheme.onTertiary
        ExecutionState.COMPLETED -> scheme.secondaryContainer to scheme.onSecondaryContainer
        ExecutionState.FAILED -> scheme.error to scheme.onError
        ExecutionState.STOPPED -> scheme.surfaceVariant to scheme.onSurfaceVariant
        ExecutionState.IDLE -> scheme.surfaceVariant to scheme.onSurfaceVariant
    }
    Text(
        text = state.name,
        color = foreground,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier
            .background(background, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

/** The three execution buttons. Each is only enabled when the state machine allows it. */
@Composable
fun RunControls(
    state: ExecutionState,
    profileEnabled: Boolean,
    onPlay: () -> Unit,
    onPush: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val paused = state == ExecutionState.PAUSED
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onPlay,
            enabled = profileEnabled && ExecutionStateMachine.canPlay(state),
            modifier = Modifier.semantics { contentDescription = "Play: start the script" }
        ) { Text("PLAY") }
        if (paused) {
            FilledTonalButton(
                onClick = onPush,
                modifier = Modifier.semantics { contentDescription = "Push: resume the paused script" }
            ) { Text("PUSH · paused") }
        } else {
            OutlinedButton(
                onClick = onPush,
                enabled = ExecutionStateMachine.canPush(state),
                modifier = Modifier.semantics { contentDescription = "Push: pause the running script" }
            ) { Text("PUSH") }
        }
        OutlinedButton(
            onClick = onEnd,
            enabled = ExecutionStateMachine.canEnd(state),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.semantics { contentDescription = "End: stop the script" }
        ) { Text("END") }
    }
}

/** Compact live output; the full terminal comes with Phase 7. */
@Composable
fun LiveOutput(lines: List<LogLine>, modifier: Modifier = Modifier, showTimestamps: Boolean = true) {
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .height(260.dp)
            .background(Color(0xFF14161A), RoundedCornerShape(8.dp))
            .padding(8.dp)
    ) {
        items(lines.size) { index ->
            val line = lines[index]
            val color = when (line.stream) {
                LogStream.STDOUT -> Color(0xFFE6E6E6)
                LogStream.STDERR -> Color(0xFFFF8A80)
                LogStream.SYSTEM -> Color(0xFF9FB4CC)
            }
            Text(
                text = (if (showTimestamps) TimeFormat.clock(line.timestamp) + "  " else "") + line.text,
                color = color,
                fontFamily = FontFamily.Monospace,
                fontStyle = if (line.stream == LogStream.SYSTEM) FontStyle.Italic else FontStyle.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
    }
}
