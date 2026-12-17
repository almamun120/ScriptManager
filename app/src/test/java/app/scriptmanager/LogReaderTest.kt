package app.scriptmanager

import app.scriptmanager.data.execution.LogExporter
import app.scriptmanager.data.execution.LogReader
import app.scriptmanager.data.execution.RunOutput
import app.scriptmanager.domain.execution.LogFormat
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.LogStream
import app.scriptmanager.domain.execution.TerminalFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class LogReaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun logFile(lines: List<LogLine>, extraRaw: List<String> = emptyList()): File {
        val file = temp.newFile()
        file.writeText((lines.map(LogFormat::encode) + extraRaw).joinToString("\n") + "\n")
        return file
    }

    private fun line(i: Int, stream: LogStream = LogStream.STDOUT, text: String = "line $i") = LogLine(i.toLong(), stream, text)

    @Test
    fun readsAllEntriesInOrder() {
        val lines = (1..5).map { line(it) }
        val result = LogReader().readTail(logFile(lines), 100)
        assertEquals(lines, result.lines)
        assertEquals(5, result.totalLines)
        assertFalse(result.truncated)
    }

    @Test
    fun keepsOnlyTheNewestLinesWhenTooLong() {
        val result = LogReader().readTail(logFile((1..10).map { line(it) }), 3)
        assertEquals(listOf("line 8", "line 9", "line 10"), result.lines.map { it.text })
        assertEquals(10, result.totalLines)
        assertTrue(result.truncated)
    }

    @Test
    fun skipsBrokenEntries() {
        val result = LogReader().readTail(logFile(listOf(line(1)), extraRaw = listOf("garbage", "5\tX\tbad stream")), 10)
        assertEquals(1, result.lines.size)
    }

    @Test
    fun carriageReturnInsideAnEntryDoesNotSplitIt() {
        val file = logFile(listOf(line(1, text = "10%\r50%\r100%"), line(2)))
        val result = LogReader().readTail(file, 10)
        assertEquals(listOf("10%\r50%\r100%", "line 2"), result.lines.map { it.text })
    }

    @Test
    fun exportWritesFilteredCompleteLog() {
        val lines = listOf(line(1), line(2, LogStream.STDERR, "ERROR boom"), line(3, LogStream.SYSTEM, "exit"))
        val out = ByteArrayOutputStream()
        val count = LogExporter.export(logFile(lines), out, TerminalFilter(showSystem = false), showTimestamps = false)
        assertEquals(2, count)
        assertEquals("line 1\n[stderr] ERROR boom\n", out.toString(Charsets.UTF_8).replace("\r\n", "\n"))
    }

    @Test
    fun exportWithTimestampsStartsWithADate() {
        val out = ByteArrayOutputStream()
        LogExporter.export(logFile(listOf(line(1))), out, TerminalFilter(), showTimestamps = true)
        assertTrue(Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3} line 1""").containsMatchIn(out.toString(Charsets.UTF_8)))
    }

    @Test
    fun clearScreenEmptiesTheBufferButKeepsTheLogFile() {
        val file = temp.newFile()
        val output = RunOutput(maxLines = 10)
        output.reset(file)
        output.append(line(1))
        output.append(line(2))
        output.publish()
        assertEquals(2, output.lines.value.size)
        output.clearScreen()
        assertTrue(output.lines.value.isEmpty())
        output.append(line(3))
        output.close()
        assertEquals(listOf("line 1", "line 2", "line 3"), LogReader().readTail(file, 10).lines.map { it.text })
    }
}
