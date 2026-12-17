package app.scriptmanager

import app.scriptmanager.domain.execution.ErrorDetector
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.LogStream
import app.scriptmanager.domain.execution.TerminalFilter
import app.scriptmanager.domain.execution.TerminalText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalFilterTest {
    private val out = LogLine(1, LogStream.STDOUT, "downloading file")
    private val err = LogLine(2, LogStream.STDERR, "frame=  10 fps=25")
    private val sys = LogLine(3, LogStream.SYSTEM, "Process exited with code 1")
    private val realError = LogLine(4, LogStream.STDERR, "ERROR: unable to download")
    private val all = listOf(out, err, sys, realError)

    @Test
    fun defaultFilterKeepsEverything() {
        assertTrue(TerminalFilter().isDefault)
        assertEquals(all, TerminalFilter().apply(all))
    }

    @Test
    fun streamSwitchesHideStreams() {
        assertEquals(listOf(out), TerminalFilter(showStderr = false, showSystem = false).apply(all))
        assertEquals(listOf(err, realError), TerminalFilter(showStdout = false, showSystem = false).apply(all))
    }

    @Test
    fun searchIsCaseInsensitiveAndTrimmed() {
        assertEquals(listOf(out), TerminalFilter(query = "  DOWNLOADING ").apply(all))
        assertEquals(listOf(realError), TerminalFilter(query = "unable").apply(all))
    }

    @Test
    fun errorsOnlyNeedsAnErrorWordNotJustStderr() {
        assertEquals(listOf(realError), TerminalFilter(errorsOnly = true).apply(all))
    }

    @Test
    fun systemLinesAreNeverErrors() {
        assertFalse(ErrorDetector.isError(LogLine(1, LogStream.SYSTEM, "error")))
        assertTrue(ErrorDetector.isError(LogLine(1, LogStream.STDOUT, "Traceback (most recent call last)")))
        assertFalse(ErrorDetector.isError(LogLine(1, LogStream.STDOUT, "terrorist")))
    }

    @Test
    fun carriageReturnShowsOnlyTheLastState() {
        assertEquals("100%", TerminalText.visibleText("10%\r50%\r100%"))
        assertEquals("plain", TerminalText.visibleText("plain"))
        assertEquals("50%", TerminalText.visibleText("10%\r50%\r"))
        assertTrue(TerminalFilter(query = "100%").accepts(LogLine(1, LogStream.STDOUT, "10%\r100%")))
        assertFalse(TerminalFilter(query = "5%").accepts(LogLine(1, LogStream.STDOUT, "5%\r100%")))
    }

    @Test
    fun longLinesAreCutOnScreenOnly() {
        val long = "x".repeat(TerminalText.MAX_DISPLAY_CHARS + 50)
        assertEquals(TerminalText.MAX_DISPLAY_CHARS + 2, TerminalText.display(long).length)
        assertEquals(long.length, TerminalText.plain(LogLine(1, LogStream.STDOUT, long), null).length)
    }

    @Test
    fun plainTextTagsStreamsAndAddsTimestamp() {
        assertEquals("12:00:00 hello", TerminalText.plain(LogLine(1, LogStream.STDOUT, "hello"), "12:00:00"))
        assertEquals("[stderr] oops", TerminalText.plain(LogLine(1, LogStream.STDERR, "oops"), null))
        assertEquals("[system] done", TerminalText.plain(LogLine(1, LogStream.SYSTEM, "done"), null))
    }

    @Test
    fun highlightRangesAreCaseInsensitiveAndNonOverlapping() {
        assertEquals(listOf(0..1, 3..4), TerminalText.highlightRanges("abxAB", "ab"))
        assertEquals(listOf(0..1, 2..3), TerminalText.highlightRanges("aaaa", "aa"))
        assertTrue(TerminalText.highlightRanges("abc", "  ").isEmpty())
        assertTrue(TerminalText.highlightRanges("abc", "z").isEmpty())
    }
}
