package app.scriptmanager

import app.scriptmanager.core.util.ByteFormat
import app.scriptmanager.data.binaries.BinaryTester
import app.scriptmanager.data.binaries.ShimWriter
import app.scriptmanager.domain.model.BinaryId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** These tests run real processes through /bin/sh, so they are skipped on systems without it. */
class BinaryTesterTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Before
    fun requireUnixShell() {
        assumeTrue(File("/bin/sh").canExecute())
    }

    private fun script(name: String, body: String, executable: Boolean = true): File {
        val file = File(temp.root, name)
        file.writeText("#!/bin/sh\n$body\n")
        file.setExecutable(executable, false)
        return file
    }

    private val tester = BinaryTester(timeoutMs = 3_000, systemPath = "/bin:/usr/bin")

    @Test
    fun passesWhenTheProgramPrintsARecognizedVersion() {
        val result = tester.test(BinaryId.FFMPEG, script("ffmpeg", "echo 'ffmpeg version n7.1 Copyright (c) 2000'"), temp.newFolder("w1"))
        assertTrue(result.error, result.ok)
        assertEquals("7.1", result.detectedVersion)
        assertEquals(0, result.exitCode)
    }

    @Test
    fun failsOnANonZeroExitCode() {
        val result = tester.test(BinaryId.FFMPEG, script("bad", "echo broken; exit 3"), temp.newFolder("w2"))
        assertFalse(result.ok)
        assertEquals(3, result.exitCode)
        assertTrue(result.error!!.contains("broken"))
    }

    @Test
    fun failsWhenTheOutputIsNotAVersion() {
        val result = tester.test(BinaryId.YT_DLP, script("odd", "echo hello"), temp.newFolder("w3"))
        assertFalse(result.ok)
        assertNull(result.detectedVersion)
        assertTrue(result.error!!.contains("not recognized"))
    }

    @Test
    fun timesOutAHangingProgram() {
        val quick = BinaryTester(timeoutMs = 300, systemPath = "/bin:/usr/bin")
        val result = quick.test(BinaryId.FFMPEG, script("hang", "sleep 5"), temp.newFolder("w4"))
        assertFalse(result.ok)
        assertTrue(result.error!!.contains("timed out"))
    }

    @Test
    fun explainsAFileThatCannotBeExecuted() {
        val result = tester.test(BinaryId.FFMPEG, script("noexec", "echo x", executable = false), temp.newFolder("w5"))
        assertFalse(result.ok)
        assertTrue(result.error!!, result.error!!.contains("Permission denied"))
    }

    @Test
    fun explainsAMissingFile() {
        val result = tester.test(BinaryId.FFMPEG, File(temp.root, "missing"), temp.newFolder("w6"))
        assertFalse(result.ok)
        assertTrue(result.error!!.contains("not found"))
    }

    @Test
    fun launcherRunsTheTargetAndPassesArgumentsUnchanged() {
        val dir = temp.newFolder("shims")
        val shim = ShimWriter.writeTemp(dir, "echo", listOf("/bin/echo"), shell = "/bin/sh")
        val process = ProcessBuilder(shim.absolutePath, "a b", "it's", "\$HOME").redirectErrorStream(true).start()
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8).trim()
        process.waitFor()
        assertEquals("a b it's \$HOME", output)
    }

    @Test
    fun launcherQuotesPathsWithSpacesAndQuotes() {
        val content = ShimWriter.content(listOf("/data/my dir/it's/tool", "script.py"), shell = "/bin/sh")
        assertEquals("#!/bin/sh\nexec '/data/my dir/it'\\''s/tool' 'script.py' \"\$@\"\n", content)
    }

    @Test
    fun launcherAsRunnerChainWorks() {
        val dir = temp.newFolder("chain")
        val runner = ShimWriter.writeTemp(dir, "runner", listOf("/bin/sh"), shell = "/bin/sh")
        val program = script("tool.sh", "echo 2025.01.15")
        val shim = ShimWriter.writeTemp(dir, "yt-dlp", listOf(runner.absolutePath, program.absolutePath), shell = "/bin/sh")
        val result = tester.test(BinaryId.YT_DLP, shim, temp.newFolder("w7"))
        assertTrue(result.error, result.ok)
        assertEquals("2025.01.15", result.detectedVersion)
    }

    @Test
    fun formatsByteSizes() {
        assertEquals("512 B", ByteFormat.size(512))
        assertEquals("1.0 KB", ByteFormat.size(1024))
        assertEquals("1.5 MB", ByteFormat.size(1_572_864))
        assertEquals("2.0 GB", ByteFormat.size(2L * 1024 * 1024 * 1024))
        assertEquals("1.0 MB/s", ByteFormat.speed(1_048_576))
    }
}
