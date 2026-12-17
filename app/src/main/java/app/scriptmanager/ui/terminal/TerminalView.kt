package app.scriptmanager.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.scriptmanager.core.util.TimeFormat
import app.scriptmanager.domain.execution.ErrorDetector
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.LogStream
import app.scriptmanager.domain.execution.TerminalText

private val TerminalBackground = Color(0xFF14161A)
private val StdoutColor = Color(0xFFE6E6E6)
private val StderrColor = Color(0xFFFF8A80)
private val SystemColor = Color(0xFF9FB4CC)
private val TimestampColor = Color(0xFF7A8594)
private val ErrorRowColor = Color(0x33FF5252)
private val MatchBackground = Color(0xFFFFEB3B)

/**
 * Scrolling log view. While [autoScroll] is on it follows the newest line. Scrolling away by hand
 * calls [onUserScrolledAway] so the caller can switch it off; matches of [query] are highlighted.
 */
@Composable
fun TerminalView(
    lines: List<LogLine>,
    query: String,
    showTimestamps: Boolean,
    autoScroll: Boolean,
    onUserScrolledAway: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val scrolledAway by rememberUpdatedState(onUserScrolledAway)

    // `lines` is a new list on every publish, so this also follows a full buffer that drops old lines.
    LaunchedEffect(lines, autoScroll) {
        if (autoScroll && lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Stop || interaction is DragInteraction.Cancel) {
                if (listState.canScrollForward) scrolledAway()
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .background(TerminalBackground, RoundedCornerShape(8.dp))
            .padding(8.dp)
    ) {
        items(count = lines.size) { index ->
            TerminalRow(lines[index], query, showTimestamps)
        }
    }
}

@Composable
private fun TerminalRow(line: LogLine, query: String, showTimestamps: Boolean) {
    val isError = remember(line) { ErrorDetector.isError(line) }
    val baseColor = when (line.stream) {
        LogStream.STDOUT -> StdoutColor
        LogStream.STDERR -> StderrColor
        LogStream.SYSTEM -> SystemColor
    }
    val text = remember(line, query, showTimestamps) {
        buildAnnotatedString {
            if (showTimestamps) {
                withStyle(SpanStyle(color = TimestampColor)) { append(TimeFormat.clock(line.timestamp) + "  ") }
            }
            val body = TerminalText.display(line.text)
            val offset = length
            append(body)
            TerminalText.highlightRanges(body, query).forEach { range ->
                addStyle(
                    SpanStyle(background = MatchBackground, color = Color.Black),
                    offset + range.first,
                    offset + range.last + 1
                )
            }
        }
    }
    Text(
        text = text,
        color = baseColor,
        fontFamily = FontFamily.Monospace,
        fontStyle = if (line.stream == LogStream.SYSTEM) FontStyle.Italic else FontStyle.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        modifier = if (isError) Modifier.fillMaxWidth().background(ErrorRowColor) else Modifier.fillMaxWidth()
    )
}
