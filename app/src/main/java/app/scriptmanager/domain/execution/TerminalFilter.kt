package app.scriptmanager.domain.execution

/** What the terminal shows: which streams, an optional text search and an "errors only" switch. */
data class TerminalFilter(
    val query: String = "",
    val showStdout: Boolean = true,
    val showStderr: Boolean = true,
    val showSystem: Boolean = true,
    val errorsOnly: Boolean = false
) {
    val isDefault: Boolean
        get() = query.isBlank() && showStdout && showStderr && showSystem && !errorsOnly

    fun accepts(line: LogLine): Boolean {
        val streamVisible = when (line.stream) {
            LogStream.STDOUT -> showStdout
            LogStream.STDERR -> showStderr
            LogStream.SYSTEM -> showSystem
        }
        if (!streamVisible) return false
        if (errorsOnly && !ErrorDetector.isError(line)) return false
        val q = query.trim()
        return q.isEmpty() || TerminalText.visibleText(line.text).contains(q, ignoreCase = true)
    }

    fun apply(lines: List<LogLine>): List<LogLine> = if (isDefault) lines else lines.filter(::accepts)
}

/**
 * Marks lines that look like errors. stderr alone is not enough: many tools (ffmpeg, yt-dlp) print
 * normal progress to stderr, so a line must also contain an error word.
 */
object ErrorDetector {
    private val pattern = Regex(
        """\b(error|errors|fatal|exception|traceback|failed|failure|panic|segmentation fault|permission denied|no such file|not found)\b""",
        RegexOption.IGNORE_CASE
    )

    fun isError(line: LogLine): Boolean = line.stream != LogStream.SYSTEM && pattern.containsMatchIn(line.text)
}

/** Text helpers shared by the terminal view, copy and export. */
object TerminalText {
    /** Longer lines are cut on screen only; copy and export of the log file stay complete. */
    const val MAX_DISPLAY_CHARS = 4_000

    /**
     * A terminal shows only the last state of a line that was redrawn with carriage returns
     * (progress bars). This returns the last non-empty segment.
     */
    fun visibleText(text: String): String {
        if (text.indexOf('\r') < 0) return text
        return text.split('\r').lastOrNull { it.isNotEmpty() } ?: ""
    }

    fun display(text: String): String {
        val visible = visibleText(text)
        return if (visible.length <= MAX_DISPLAY_CHARS) visible else visible.substring(0, MAX_DISPLAY_CHARS) + " …"
    }

    /** One line of copied or exported text. [timestamp] is already formatted, null = none. */
    fun plain(line: LogLine, timestamp: String?): String {
        val tag = when (line.stream) {
            LogStream.STDOUT -> ""
            LogStream.STDERR -> "[stderr] "
            LogStream.SYSTEM -> "[system] "
        }
        return (if (timestamp != null) "$timestamp " else "") + tag + visibleText(line.text)
    }

    /** Non-overlapping, case-insensitive match ranges of [query] in [text]. */
    fun highlightRanges(text: String, query: String): List<IntRange> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val result = ArrayList<IntRange>()
        var from = 0
        while (true) {
            val index = text.indexOf(q, from, ignoreCase = true)
            if (index < 0) break
            result += index until index + q.length
            from = index + q.length
        }
        return result
    }
}
