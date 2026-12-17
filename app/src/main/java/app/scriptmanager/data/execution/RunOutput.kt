package app.scriptmanager.data.execution

import app.scriptmanager.domain.execution.LogFormat
import app.scriptmanager.domain.execution.LogLine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedWriter
import java.io.File
import java.io.IOException

/**
 * Output of the current/last run of one profile: the newest lines for the screen (bounded) and the
 * complete log in a file. Lines are published in batches ([publish]) so fast output does not flood the UI.
 */
class RunOutput(private val maxLines: Int = MAX_SCREEN_LINES) {
    private val lock = Any()
    private val buffer = ArrayDeque<LogLine>()
    private var dirty = false
    private var writer: BufferedWriter? = null
    private val _lines = MutableStateFlow<List<LogLine>>(emptyList())
    val lines: StateFlow<List<LogLine>> = _lines.asStateFlow()

    /** Starts a new run: clears the screen buffer and opens [logFile] (null = no file). */
    fun reset(logFile: File?) {
        synchronized(lock) {
            closeWriterLocked()
            buffer.clear()
            dirty = true
            writer = logFile?.let {
                it.parentFile?.mkdirs()
                it.bufferedWriter(Charsets.UTF_8)
            }
        }
        publish()
    }

    fun append(line: LogLine) {
        synchronized(lock) {
            buffer.addLast(line)
            while (buffer.size > maxLines) buffer.removeFirst()
            dirty = true
            try {
                writer?.apply {
                    write(LogFormat.encode(line))
                    newLine()
                }
            } catch (e: IOException) {
                writer = null // disk full or similar: keep showing output on screen
            }
        }
    }

    /** Publishes new lines to [lines] and flushes the log file. */
    fun publish() {
        synchronized(lock) {
            try {
                writer?.flush()
            } catch (e: IOException) {
                writer = null
            }
            if (dirty) {
                _lines.value = buffer.toList()
                dirty = false
            }
        }
    }

    /** Empties the screen buffer only. The log file keeps everything that was written. */
    fun clearScreen() {
        synchronized(lock) {
            buffer.clear()
            dirty = true
        }
        publish()
    }

    fun close() {
        synchronized(lock) { closeWriterLocked() }
        publish()
    }

    private fun closeWriterLocked() {
        try {
            writer?.close()
        } catch (e: IOException) {
            // nothing more to do
        }
        writer = null
    }

    companion object {
        const val MAX_SCREEN_LINES = 2_000
    }
}
