package app.scriptmanager.data.execution

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.scriptmanager.domain.execution.LogLine
import app.scriptmanager.domain.execution.LogStream
import app.scriptmanager.domain.execution.SecretMasker
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** A script running inside Termux. Output and control go over a token checked localhost socket. */
class TermuxProcess private constructor(
    val pid: Int,
    private val socket: Socket,
    private val input: java.io.BufferedReader,
    private val masker: SecretMasker,
    private val sink: (LogLine) -> Unit
) {
    private val acks = LinkedBlockingQueue<String>()

    fun awaitExit(): Int = socket.use {
        while (true) {
            val line = input.readLine() ?: break
            val body = line.drop(2)
            when (line.firstOrNull()) {
                'O' -> sink(LogLine(System.currentTimeMillis(), LogStream.STDOUT, masker.mask(body)))
                'E' -> sink(LogLine(System.currentTimeMillis(), LogStream.STDERR, masker.mask(body)))
                'A' -> acks.put(body)
                'X' -> return@use body.toIntOrNull() ?: -1
            }
        }
        -1
    }

    @Synchronized
    private fun send(command: String): ProcessController.Result = try {
        acks.clear()
        socket.getOutputStream().apply { write("$command\n".toByteArray()); flush() }
        if (acks.poll(5, TimeUnit.SECONDS) == command.substringBefore(' ')) ProcessController.Result(true)
        else ProcessController.Result(false, "Termux did not confirm the command.")
    } catch (e: IOException) {
        ProcessController.Result(false, "Lost the connection to Termux.")
    }

    fun input(text: String) = send("I $text")
    fun suspend() = send("S")
    fun resume() = send("C")
    fun terminate() = send("K")

    companion object {
        lateinit var appContext: Context

        // '§' stands for the shell's dollar sign: Kotlin would read a real one as its own variable.
        private val WRAPPER = """
            exec 3<>/dev/tcp/127.0.0.1/"§1" || exit 97
            echo "§2" >&3
            eval "§3"
            d=§(mktemp -d); printf '%s' "§4" > "§d/s.sh"; shift 4
            mkfifo "§d/o" "§d/e" "§d/i"
            exec 4<> "§d/i"
            (while IFS= read -r l || [ -n "§l" ]; do printf 'O %s\n' "§l" >&3; done < "§d/o") & a=§!
            (while IFS= read -r l || [ -n "§l" ]; do printf 'E %s\n' "§l" >&3; done < "§d/e") & b=§!
            mkdir -p "§HOME/ScriptManager" && cd "§HOME/ScriptManager"
            set -m
            bash "§d/s.sh" "§@" < "§d/i" > "§d/o" 2> "§d/e" &
            p=§!
            echo "P §p" >&3
            (while IFS= read -r c <&3; do
              case §c in
                "I "*) printf '%s\n' "§{c#I }" >&4 ;;
                S) kill -STOP -- -§p ;;
                C) kill -CONT -- -§p ;;
                K) kill -TERM -- -§p; kill -CONT -- -§p; (sleep 3; kill -KILL -- -§p) 2>/dev/null & ;;
              esac
              echo "A §{c%% *}" >&3
            done) & r=§!
            wait -f §p; code=§?
            wait §a §b
            echo "X §code" >&3
            kill §r; rm -rf "§d"
        """.trimIndent().replace('§', '$')

        private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

        @Throws(IOException::class)
        fun start(
            script: String,
            args: List<String>,
            env: Map<String, String>,
            masker: SecretMasker,
            sink: (LogLine) -> Unit
        ): TermuxProcess {
            val token = UUID.randomUUID().toString()
            val exports = env.filterKeys { it.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) }
                .entries.joinToString("\n") { "export ${it.key}=${quote(it.value)}" }
            ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 15_000
                val intent = Intent("com.termux.RUN_COMMAND")
                    .setClassName("com.termux", "com.termux.app.RunCommandService")
                    .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                    .putExtra(
                        "com.termux.RUN_COMMAND_ARGUMENTS",
                        (listOf("-c", WRAPPER, "sm", server.localPort.toString(), token, exports, script) + args).toTypedArray()
                    )
                    .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                try {
                    checkNotNull(ContextCompat.startForegroundService(appContext, intent).let { true })
                } catch (e: RuntimeException) {
                    throw IOException("Cannot reach Termux. Install it and allow the Termux command permission. (${e.message})")
                }
                try {
                    val socket = server.accept()
                    socket.soTimeout = 5_000
                    val input = socket.getInputStream().bufferedReader()
                    if (input.readLine() != token) throw IOException("Unexpected connection.")
                    val pid = input.readLine()?.removePrefix("P ")?.toIntOrNull()
                        ?: throw IOException("Termux could not start the script.")
                    socket.soTimeout = 0
                    return TermuxProcess(pid, socket, input, masker, sink)
                } catch (e: java.net.SocketTimeoutException) {
                    throw IOException("Termux did not answer. Set allow-external-apps=true and open Termux once.")
                }
            }
        }
    }
}
