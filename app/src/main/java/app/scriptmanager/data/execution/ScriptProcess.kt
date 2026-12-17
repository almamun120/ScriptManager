package app.scriptmanager.data.execution

import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.LogStream
import app.scriptmanager.domain.execution.SecretMasker
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.concurrent.thread

/** Reads the pid of a started [Process]: Process.pid() on API 33+/JDK 9+, the private field before that. */
object ProcessPid {
    fun of(process: Process): Int? {
        try {
            val method = Process::class.java.getMethod("pid")
            return (method.invoke(process) as Number).toInt()
        } catch (e: ReflectiveOperationException) {
            // fall through to the field used by older Android versions
        }
        return try {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            field.getInt(process)
        } catch (e: ReflectiveOperationException) {
            null
        } catch (e: RuntimeException) {
            null
        }
    }
}

data class LaunchSpec(
    val command: List<String>,
    val workDir: File,
    val environment: Map<String, String>,
    val masker: SecretMasker = SecretMasker(emptyList())
)

/**
 * One running script: the OS process, two reader threads (stdout and stderr stay separate),
 * and pause/resume/terminate through [ProcessController].
 */
class ScriptProcess private constructor(
    private val process: Process,
    val pid: Int,
    private val controller: ProcessController,
    private val readers: List<Thread>,
    private val streams: List<InputStream>
) {
    fun awaitExit(): Int {
        val code = process.waitFor()
        // A background grandchild can keep the pipes open forever: do not wait for it.
        readers.forEach { it.join(READER_JOIN_MS) }
        streams.forEach { runCatching { it.close() } }
        return code
    }

    fun isAlive(): Boolean = controller.isAlive(pid)
    fun suspend(): ProcessController.Result = controller.suspend(pid)
    fun resume(): ProcessController.Result = controller.resume(pid)
    fun terminate(graceMs: Long = 3_000): ProcessController.Result = controller.terminate(pid, graceMs)

    companion object {
        private const val READER_JOIN_MS = 1_500L
        const val MAX_LINE_CHARS = 8_192

        /**
         * Starts the process. Every output line (split at 8192 characters, secrets masked) goes to [sink].
         * Throws [IOException] when the program cannot be started.
         */
        @Throws(IOException::class)
        fun start(spec: LaunchSpec, controller: ProcessController, sink: (LogLine) -> Unit): ScriptProcess {
            val builder = ProcessBuilder(spec.command).directory(spec.workDir)
            builder.environment().clear()
            builder.environment().putAll(spec.environment)
            val process = builder.start()
            val pid = ProcessPid.of(process)
            if (pid == null) {
                process.destroy()
                throw IOException("The process id could not be determined, so pause and stop would not work.")
            }
            process.outputStream.close() // scripts get no stdin
            val out = reader(process.inputStream, LogStream.STDOUT, spec.masker, sink)
            val err = reader(process.errorStream, LogStream.STDERR, spec.masker, sink)
            return ScriptProcess(process, pid, controller, listOf(out, err), listOf(process.inputStream, process.errorStream))
        }

        private fun reader(input: InputStream, stream: LogStream, masker: SecretMasker, sink: (LogLine) -> Unit): Thread =
            thread(isDaemon = true, name = "script-${stream.name.lowercase()}") {
                try {
                    readLines(input) { text -> sink(LogLine(System.currentTimeMillis(), stream, masker.mask(text))) }
                } catch (e: IOException) {
                    // stream closed while the process was being stopped
                }
            }

        /** Splits on \n (a trailing \r is dropped) and cuts lines longer than [MAX_LINE_CHARS]. */
        internal fun readLines(input: InputStream, emit: (String) -> Unit) {
            val reader = input.bufferedReader(Charsets.UTF_8)
            val line = StringBuilder()
            while (true) {
                val c = reader.read()
                if (c < 0) break
                if (c == '\n'.code) {
                    emit(line.toString().trimEnd('\r'))
                    line.setLength(0)
                } else {
                    line.append(c.toChar())
                    if (line.length >= MAX_LINE_CHARS) {
                        emit(line.toString())
                        line.setLength(0)
                    }
                }
            }
            if (line.isNotEmpty()) emit(line.toString().trimEnd('\r'))
        }
    }
}
