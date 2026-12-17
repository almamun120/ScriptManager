package app.scriptmanager.data.execution

import app.scriptmanager.domain.execution.LogFormat
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.TerminalFilter
import app.scriptmanager.domain.execution.TerminalText
import java.io.File
import java.io.OutputStream
import java.io.Reader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Calls [block] for every line, splitting only at '\n' (a '\r' inside a line is progress-bar output). */
internal fun Reader.forEachLogLine(block: (String) -> Unit) {
    val buffer = CharArray(8_192)
    val line = StringBuilder()
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        for (i in 0 until read) {
            val c = buffer[i]
            if (c == '\n') {
                block(line.toString())
                line.setLength(0)
            } else {
                line.append(c)
            }
        }
    }
    if (line.isNotEmpty()) block(line.toString())
}

/** Reads saved run logs (`files/logs/run-<id>.log`). */
class LogReader {
    data class Result(val lines: List<LogLine>, val totalLines: Int) {
        val truncated: Boolean get() = totalLines > lines.size
    }

    /** Returns the newest [maxLines] entries and how many entries the file has. Unreadable entries are skipped. */
    fun readTail(file: File, maxLines: Int): Result {
        val tail = ArrayDeque<LogLine>()
        var total = 0
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            reader.forEachLogLine { raw ->
                val line = LogFormat.decode(raw) ?: return@forEachLogLine
                total++
                tail.addLast(line)
                if (tail.size > maxLines) tail.removeFirst()
            }
        }
        return Result(tail.toList(), total)
    }
}

/** Writes a complete log file to a destination stream, streaming line by line (no size limit in memory). */
object LogExporter {
    /** Returns the number of lines written. Does not close [out]. */
    fun export(source: File, out: OutputStream, filter: TerminalFilter, showTimestamps: Boolean): Int {
        val writer = out.bufferedWriter(Charsets.UTF_8)
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
        var count = 0
        source.bufferedReader(Charsets.UTF_8).use { reader ->
            reader.forEachLogLine { raw ->
                val line = LogFormat.decode(raw) ?: return@forEachLogLine
                if (!filter.accepts(line)) return@forEachLogLine
                writer.write(TerminalText.plain(line, if (showTimestamps) format.format(Date(line.timestamp)) else null))
                writer.newLine()
                count++
            }
        }
        writer.flush()
        return count
    }
}
