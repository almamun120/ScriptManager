package app.scriptmanager

import app.scriptmanager.data.execution.ExecutionEnvironment
import app.scriptmanager.data.execution.ProcStat
import app.scriptmanager.data.execution.ProcStatParser
import app.scriptmanager.data.execution.RunOutput
import app.scriptmanager.domain.binaries.VersionOutputParser
import app.scriptmanager.domain.execution.ExecutionStateMachine
import app.scriptmanager.domain.execution.LogFormat
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.LogStream
import app.scriptmanager.domain.execution.SecretMasker
import app.scriptmanager.domain.model.BinaryId
import app.scriptmanager.domain.model.ExecutionState
import app.scriptmanager.domain.model.RawVariable
import app.scriptmanager.domain.variables.StageDirection
import app.scriptmanager.domain.variables.VariableParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ExecutionLogicTest {

    @get:Rule
    val temp = TemporaryFolder()

    // ---- state machine -------------------------------------------------------------------------

    @Test
    fun playIsOnlyAllowedWhenNothingIsActive() {
        val allowed = ExecutionState.entries.filter { ExecutionStateMachine.canPlay(it) }.toSet()
        assertEquals(
            setOf(ExecutionState.IDLE, ExecutionState.COMPLETED, ExecutionState.FAILED, ExecutionState.STOPPED),
            allowed
        )
    }

    @Test
    fun pushOnlyWorksWhileRunningOrPaused() {
        val allowed = ExecutionState.entries.filter { ExecutionStateMachine.canPush(it) }.toSet()
        assertEquals(setOf(ExecutionState.RUNNING, ExecutionState.PAUSED), allowed)
    }

    @Test
    fun endOnlyWorksWhileAProcessIsActiveAndNotAlreadyStopping() {
        val allowed = ExecutionState.entries.filter { ExecutionStateMachine.canEnd(it) }.toSet()
        assertEquals(setOf(ExecutionState.STARTING, ExecutionState.RUNNING, ExecutionState.PAUSED), allowed)
    }

    @Test
    fun pauseAndResumeToggleBetweenRunningAndPaused() {
        assertTrue(ExecutionStateMachine.canTransition(ExecutionState.RUNNING, ExecutionState.PAUSED))
        assertTrue(ExecutionStateMachine.canTransition(ExecutionState.PAUSED, ExecutionState.RUNNING))
    }

    @Test
    fun aStoppedRunCannotBeResumedOnlyRestarted() {
        assertFalse(ExecutionStateMachine.canTransition(ExecutionState.STOPPED, ExecutionState.RUNNING))
        assertFalse(ExecutionStateMachine.canTransition(ExecutionState.STOPPED, ExecutionState.PAUSED))
        assertTrue(ExecutionStateMachine.canTransition(ExecutionState.STOPPED, ExecutionState.STARTING))
        assertFalse(ExecutionStateMachine.canTransition(ExecutionState.STOPPING, ExecutionState.RUNNING))
    }

    @Test
    fun invalidTransitionsAreRejected() {
        assertFalse(ExecutionStateMachine.canTransition(ExecutionState.IDLE, ExecutionState.RUNNING))
        assertFalse(ExecutionStateMachine.canTransition(ExecutionState.RUNNING, ExecutionState.STARTING))
        assertFalse(ExecutionStateMachine.canTransition(ExecutionState.COMPLETED, ExecutionState.PAUSED))
        assertFalse(ExecutionStateMachine.canTransition(ExecutionState.PAUSED, ExecutionState.COMPLETED))
    }

    @Test
    fun finalStateFollowsStopRequestAndExitCode() {
        assertEquals(ExecutionState.STOPPED, ExecutionStateMachine.finalState(stopRequested = true, exitCode = 0))
        assertEquals(ExecutionState.STOPPED, ExecutionStateMachine.finalState(stopRequested = true, exitCode = 143))
        assertEquals(ExecutionState.COMPLETED, ExecutionStateMachine.finalState(stopRequested = false, exitCode = 0))
        assertEquals(ExecutionState.FAILED, ExecutionStateMachine.finalState(stopRequested = false, exitCode = 2))
    }

    @Test
    fun terminalStatesAreExactlyTheFinishedOnes() {
        val terminal = ExecutionState.entries.filter { ExecutionStateMachine.isTerminal(it) }.toSet()
        assertEquals(setOf(ExecutionState.COMPLETED, ExecutionState.FAILED, ExecutionState.STOPPED), terminal)
        assertTrue(ExecutionState.entries.filter { it.isActive }.none { ExecutionStateMachine.isTerminal(it) })
    }

    // ---- log format and secrets ----------------------------------------------------------------

    @Test
    fun logLinesRoundTrip() {
        val line = LogLine(1_700_000_000_123, LogStream.STDERR, "tab\there and unicode বাংলা")
        assertEquals(line, LogFormat.decode(LogFormat.encode(line)))
    }

    @Test
    fun invalidLogLinesAreRejected() {
        assertNull(LogFormat.decode("no tabs"))
        assertNull(LogFormat.decode("abc\tO\ttext"))
        assertNull(LogFormat.decode("123\tX\ttext"))
        assertNull(LogFormat.decode("123\tOO\ttext"))
    }

    @Test
    fun secretsAreMaskedLongestFirstAndShortOnesIgnored() {
        val masker = SecretMasker(listOf("abc", "abcdef", "ab"))
        assertEquals("token=*** and ***", masker.mask("token=abcdef and abc"))
        assertEquals("ab stays", masker.mask("ab stays"))
        assertEquals("nothing", SecretMasker(emptyList()).mask("nothing"))
    }

    // ---- /proc ---------------------------------------------------------------------------------

    @Test
    fun parsesProcStatIncludingOddProcessNames() {
        assertEquals(ProcStat(123, 1, 'S'), ProcStatParser.parse("123 (bash) S 1 123 123 0 -1 4194304"))
        assertEquals(ProcStat(42, 7, 'T'), ProcStatParser.parse("42 (a (b) c d) T 7 42 42 0"))
        assertNull(ProcStatParser.parse("garbage"))
        assertNull(ProcStatParser.parse("12 (x) "))
    }

    // ---- environment ---------------------------------------------------------------------------

    @Test
    fun environmentIsControlledByTheApp() {
        val work = File("/data/work")
        val env = ExecutionEnvironment.build(
            inherited = mapOf("ANDROID_ROOT" to "/system", "PATH" to "/evil"),
            profileEnv = mapOf("PATH" to "/also-evil", "MY_FLAG" to "1"),
            formEnv = mapOf("VAR_url" to "https://x"),
            profileId = "p1",
            workDir = work,
            homeDir = File("/data/home/p1"),
            runDir = File("/data/tmp/run"),
            binDir = File("/data/bin/current")
        )
        assertEquals(File("/data/bin/current").absolutePath + ":/system/bin:/system/xbin", env["PATH"])
        assertEquals(File("/data/home/p1").absolutePath, env["HOME"])
        assertEquals(File("/data/tmp/run").absolutePath, env["TMPDIR"])
        assertEquals(work.absolutePath, env["PWD"])
        assertEquals("1", env["MY_FLAG"])
        assertEquals("https://x", env["VAR_url"])
        assertEquals("/system", env["ANDROID_ROOT"])
        assertEquals("p1", env["SM_PROFILE_ID"])
    }

    // ---- run output ----------------------------------------------------------------------------

    @Test
    fun runOutputKeepsTheNewestLinesOnScreenAndEverythingInTheFile() {
        val output = RunOutput(maxLines = 3)
        val file = File(temp.root, "logs/run.log")
        output.reset(file)
        (1..5).forEach { output.append(LogLine(it.toLong(), LogStream.STDOUT, "line $it")) }
        output.publish()
        assertEquals(listOf("line 3", "line 4", "line 5"), output.lines.value.map { it.text })
        output.close()
        val saved = file.readLines().mapNotNull { LogFormat.decode(it) }
        assertEquals((1..5).map { "line $it" }, saved.map { it.text })
    }

    @Test
    fun resettingClearsTheScreenBuffer() {
        val output = RunOutput()
        output.reset(null)
        output.append(LogLine(1, LogStream.STDOUT, "old"))
        output.publish()
        assertEquals(1, output.lines.value.size)
        output.reset(null)
        assertTrue(output.lines.value.isEmpty())
    }

    // ---- variables: folder staging direction and BusyBox ---------------------------------------

    private fun parse(json: String) = VariableParser.parse(listOf(RawVariable("f", json)))

    @Test
    fun folderPickerDirectionDefaultsToOutAndCanBeChanged() {
        assertEquals(StageDirection.OUT, parse("""{"name":"f","type":"folder_picker"}""").defs.single().stageDirection)
        assertEquals(StageDirection.IN, parse("""{"name":"f","type":"folder_picker","direction":"in"}""").defs.single().stageDirection)
        assertEquals(StageDirection.BOTH, parse("""{"name":"f","type":"folder_picker","direction":"both"}""").defs.single().stageDirection)
    }

    @Test
    fun invalidDirectionIsRejected() {
        assertTrue(parse("""{"name":"f","type":"folder_picker","direction":"sideways"}""").hasErrors)
        assertTrue(parse("""{"name":"f","type":"text","direction":"in"}""").hasErrors)
    }

    @Test
    fun parsesBusyBoxVersionOutput() {
        assertEquals(
            "1.36.1",
            VersionOutputParser.parse(BinaryId.BUSYBOX, "BusyBox v1.36.1 (2024-01-01 10:00:00 UTC) multi-call binary.")
        )
        assertNull(VersionOutputParser.parse(BinaryId.BUSYBOX, "sh: busybox: not found"))
    }
}
