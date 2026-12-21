package app.scriptmanager

import app.scriptmanager.data.execution.LaunchSpec
import app.scriptmanager.data.execution.ProcFs
import app.scriptmanager.data.execution.ProcessController
import app.scriptmanager.data.execution.ProcessPid
import app.scriptmanager.data.execution.RealProcFs
import app.scriptmanager.data.execution.ScriptProcess
import app.scriptmanager.data.execution.Signal
import app.scriptmanager.data.execution.Signals
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.LogStream
import app.scriptmanager.domain.execution.SecretMasker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Sends signals through `kill`, so the tests work on a normal Linux JVM (no android.system.Os). */
private class ShellSignals : Signals {
    override fun send(pid: Int, signal: Signal): Boolean {
        val process = ProcessBuilder("/bin/sh", "-c", "kill -${signal.name} $pid").redirectErrorStream(true).start()
        process.inputStream.readBytes()
        return process.waitFor() == 0
    }
}

/**
 * Real processes, real signals, real /proc. Skipped on systems without /proc and /bin/sh.
 * This proves the pause/resume/stop logic on Linux; it does not prove Android behaviour.
 */
class ProcessControlIntegrationTest {

    private val procFs: ProcFs = RealProcFs()
    private val controller = ProcessController(ShellSignals(), procFs)
    private val started = mutableListOf<ScriptProcess>()

    @Before
    fun requireLinux() {
        assumeTrue(File("/proc/self/stat").exists() && File("/bin/sh").canExecute())
    }

    @After
    fun cleanUp() {
        started.forEach { runCatching { it.terminate(300) } }
    }

    private fun start(
        script: String,
        env: Map<String, String> = mapOf("PATH" to "/usr/bin:/bin"),
        masker: SecretMasker = SecretMasker(emptyList()),
        sink: (LogLine) -> Unit = {}
    ): ScriptProcess {
        val spec = LaunchSpec(
            listOf("/bin/sh", "-c", script),
            File(System.getProperty("java.io.tmpdir")),
            env,
            masker
        )
        return ScriptProcess.start(spec, controller, sink).also { started += it }
    }

    private fun eventually(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(25)
        }
        return condition()
    }

    @Test
    fun readsThePidOfTheProcess() {
        val process = start("sleep 5")
        assertTrue(process.pid > 0)
        assertTrue(controller.isAlive(process.pid))
    }

    @Test
    fun stdoutAndStderrStaySeparateAndTheExitCodeIsReported() {
        val lines = CopyOnWriteArrayList<LogLine>()
        val process = start("echo out; echo err 1>&2; exit 3") { lines += it }
        assertEquals(3, process.awaitExit())
        assertTrue(lines.any { it.stream == LogStream.STDOUT && it.text == "out" })
        assertTrue(lines.any { it.stream == LogStream.STDERR && it.text == "err" })
        assertFalse(lines.any { it.stream == LogStream.STDOUT && it.text == "err" })
    }

    @Test
    fun onlyTheGivenEnvironmentIsPassed() {
        val lines = CopyOnWriteArrayList<LogLine>()
        val process = start(
            "echo \"url=\$VAR_url\"; echo \"home=\${HOME:-unset}\"",
            env = mapOf("PATH" to "/usr/bin:/bin", "VAR_url" to "https://example.org")
        ) { lines += it }
        process.awaitExit()
        assertEquals(listOf("url=https://example.org", "home=unset"), lines.map { it.text })
    }

    @Test
    fun secretsNeverReachTheOutput() {
        val lines = CopyOnWriteArrayList<LogLine>()
        val process = start(
            "echo password is hunter2; echo hunter2 1>&2",
            masker = SecretMasker(listOf("hunter2"))
        ) { lines += it }
        process.awaitExit()
        assertTrue(lines.any { it.text == "password is ***" })
        assertTrue(lines.none { it.text.contains("hunter2") })
    }

    @Test
    fun veryLongLinesAreSplit() {
        val lines = CopyOnWriteArrayList<LogLine>()
        val process = start("head -c 20000 /dev/zero | tr '\\0' a; echo") { lines += it }
        process.awaitExit()
        assertEquals(listOf(8192, 8192, 3616), lines.map { it.text.length })
    }

    @Test
    fun pauseReallyStopsTheScriptAndResumeContinuesTheSameProcess() {
        val lines = CopyOnWriteArrayList<LogLine>()
        val process = start("i=0; while true; do i=\$((i+1)); echo \$i; sleep 0.05; done") { lines += it }
        assertTrue(eventually { lines.size >= 3 })

        val paused = process.suspend()
        assertTrue(paused.message, paused.ok)
        controller.tree(process.pid).forEach { pid ->
            assertTrue("pid $pid should be stopped", procFs.stat(pid)!!.state in setOf('T', 't', 'Z')) // Z: already exited
        }
        Thread.sleep(1_000) // slow CI runners need time to drain buffered output
        val countWhilePaused = lines.size
        Thread.sleep(400)
        assertEquals("no output may appear while paused", countWhilePaused, lines.size)

        val resumed = process.resume()
        assertTrue(resumed.message, resumed.ok)
        assertTrue(eventually { lines.size > countWhilePaused + 2 })
        // the counter continued instead of restarting: the process is the same one
        val numbers = lines.map { it.text.toInt() }
        assertEquals(numbers.sorted(), numbers)
        assertEquals(numbers.size, numbers.distinct().size)
    }

    @Test
    fun pauseAndResumeCoverChildProcessesToo() {
        val process = start("sleep 60 & sleep 60 & wait")
        assertTrue(eventually { controller.tree(process.pid).size >= 3 })
        val members = controller.tree(process.pid)

        assertTrue(process.suspend().ok)
        members.forEach { assertTrue(procFs.stat(it)!!.state in setOf('T', 't')) }
        assertTrue(process.resume().ok)
        members.forEach { assertFalse(procFs.stat(it)!!.state in setOf('T', 't')) }
    }

    @Test
    fun endKillsTheWholeTreeAndTheProcessCannotBeResumedAfterwards() {
        val process = start("sleep 60 & sleep 60 & wait")
        assertTrue(eventually { controller.tree(process.pid).size >= 3 })
        val members = controller.tree(process.pid)

        val result = process.terminate(2_000)
        assertTrue(result.message, result.ok)
        process.awaitExit()
        assertTrue(eventually { members.none { controller.isAlive(it) } })
        assertFalse(process.resume().ok)
        assertFalse(process.suspend().ok)
    }

    @Test
    fun endWorksOnAPausedScript() {
        val process = start("while true; do sleep 0.1; done")
        assertTrue(eventually { controller.tree(process.pid).size >= 2 })
        assertTrue(process.suspend().ok)
        assertTrue(process.terminate(2_000).ok)
        process.awaitExit()
        assertFalse(controller.isAlive(process.pid))
    }

    @Test
    fun endEscalatesToKillWhenTheScriptIgnoresTerm() {
        val process = start("trap '' TERM; while true; do sleep 0.1; done")
        Thread.sleep(400) // let the shell install the trap
        val result = process.terminate(graceMs = 300)
        assertTrue(result.message, result.ok)
        process.awaitExit()
        assertFalse(controller.isAlive(process.pid))
    }

    @Test
    fun controlsRefuseAProcessThatAlreadyEnded() {
        val process = start("true")
        process.awaitExit()
        assertFalse(process.suspend().ok)
        assertFalse(process.resume().ok)
    }

    @Test
    fun pidLookupWorksForAnyProcess() {
        val process = ProcessBuilder("/bin/sh", "-c", "sleep 2").start()
        try {
            // Process.pid() is not in android.jar, which unit tests compile against; check against /proc instead.
            val pid = ProcessPid.of(process) ?: error("pid not available")
            assertTrue("pid $pid", pid > 0)
            assertTrue(java.io.File("/proc/$pid").exists())
        } finally {
            process.destroy()
        }
    }
}
