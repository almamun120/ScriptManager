package app.scriptmanager.data.binaries

import app.scriptmanager.domain.binaries.VersionOutputParser
import app.scriptmanager.domain.model.BinaryId
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Runs `<binary> --version` and only reports success when the process exits with 0 and the output
 * contains a recognizable version. A binary is never shown as installed before this passes.
 */
class BinaryTester(
    private val timeoutMs: Long = 20_000,
    private val systemPath: String = "/system/bin"
) {
    data class Result(
        val ok: Boolean,
        val exitCode: Int?,
        val output: String,
        val detectedVersion: String?,
        val error: String?
    )

    fun test(id: BinaryId, executable: File, workDir: File, extraPath: List<File> = emptyList()): Result {
        workDir.mkdirs()
        val builder = ProcessBuilder(listOf(executable.absolutePath) + id.versionArgs)
            .directory(workDir)
            .redirectErrorStream(true)
        builder.environment().apply {
            put("PATH", (extraPath.map { it.absolutePath } + systemPath).joinToString(":"))
            put("HOME", workDir.absolutePath)
            put("TMPDIR", workDir.absolutePath)
        }
        val process = try {
            builder.start()
        } catch (e: IOException) {
            return Result(false, null, "", null, explainStartFailure(e))
        }

        val output = ByteArrayOutputStream()
        val reader = thread(isDaemon = true, name = "binary-test-output") {
            try {
                process.inputStream.use { input ->
                    val buffer = ByteArray(4096)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        synchronized(output) {
                            val room = MAX_OUTPUT - output.size()
                            if (room > 0) output.write(buffer, 0, minOf(read, room))
                        }
                    }
                }
            } catch (e: IOException) {
                // The process was killed; whatever was read so far is enough.
            }
        }

        val deadline = System.currentTimeMillis() + timeoutMs
        var exitCode: Int? = null
        while (System.currentTimeMillis() < deadline) {
            try {
                exitCode = process.exitValue()
                break
            } catch (e: IllegalThreadStateException) {
                Thread.sleep(25)
            }
        }
        if (exitCode == null) {
            process.destroy()
            reader.join(1_000)
            return Result(false, null, snapshot(output), null, "The test timed out after ${timeoutMs / 1000} seconds.")
        }
        reader.join(1_000)
        val text = snapshot(output)
        if (exitCode != 0) {
            return Result(false, exitCode, text, null, "It exited with code $exitCode. ${text.take(200).trim()}".trim())
        }
        val version = VersionOutputParser.parse(id, text)
            ?: return Result(false, 0, text, null, "The version output was not recognized: ${text.take(120).trim()}")
        return Result(true, 0, text, version, null)
    }

    private fun snapshot(output: ByteArrayOutputStream): String =
        synchronized(output) { output.toString(Charsets.UTF_8.name()) }

    private fun explainStartFailure(e: IOException): String {
        val message = e.message.orEmpty()
        return when {
            "error=13" in message -> "Permission denied: this location does not allow running programs."
            "error=8" in message -> "Exec format error: the binary was built for a different CPU or is not an executable."
            "error=2" in message -> "File or required interpreter not found: $message"
            else -> "Could not start the program: $message"
        }
    }

    private companion object {
        const val MAX_OUTPUT = 64 * 1024
    }
}
