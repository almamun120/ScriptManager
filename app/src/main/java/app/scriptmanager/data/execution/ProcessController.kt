package app.scriptmanager.data.execution

/**
 * Pause, resume and stop a process together with all of its descendants.
 *
 * Android gives no process-group API to apps, so the process tree is rebuilt from the parent
 * pids in /proc each time. Every result is verified by reading the real process state; the UI is
 * only changed when verification passed. Limitation: a descendant that was already re-parented to
 * init (a daemonized grandchild whose parent exited) is no longer part of the tree.
 */
class ProcessController(
    private val signals: Signals,
    private val procFs: ProcFs,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) }
) {
    data class Result(val ok: Boolean, val message: String? = null)

    /** [root] and all its descendants, root first (breadth first). Empty when root is gone. */
    fun tree(root: Int): List<Int> {
        val stats = procFs.allPids().mapNotNull { procFs.stat(it) }
        if (stats.none { it.pid == root }) return emptyList()
        val children = stats.groupBy { it.parentPid }
        val result = mutableListOf(root)
        var index = 0
        while (index < result.size) {
            children[result[index]]?.forEach { if (it.pid !in result) result += it.pid }
            index++
        }
        return result
    }

    fun isAlive(pid: Int): Boolean = procFs.stat(pid)?.let { it.state != 'Z' && it.state != 'X' } ?: false

    /** SIGSTOP the whole tree and verify that every member is really stopped (state T). */
    fun suspend(root: Int): Result {
        if (!isAlive(root)) return Result(false, "The process is not running.")
        repeat(MAX_PASSES) {
            val members = tree(root)
            members.forEach { signals.send(it, Signal.STOP) }
            sleeper(30)
            val now = tree(root)
            if (now.all { it in members }) return verifyStopped(root, expectStopped = true)
        }
        return verifyStopped(root, expectStopped = true)
    }

    /** SIGCONT the whole tree and verify that nobody is stopped any more. */
    fun resume(root: Int): Result {
        if (!isAlive(root)) return Result(false, "The process is not running.")
        tree(root).forEach { signals.send(it, Signal.CONT) }
        return verifyStopped(root, expectStopped = false)
    }

    private fun verifyStopped(root: Int, expectStopped: Boolean): Result {
        val deadline = System.currentTimeMillis() + VERIFY_TIMEOUT_MS
        var wrong: List<Int>
        do {
            val members = tree(root)
            wrong = members.filter { pid ->
                val state = procFs.stat(pid)?.state
                state != null && state != 'Z' && (state == 'T' || state == 't') != expectStopped
            }
            if (members.isEmpty()) return Result(false, "The process ended.")
            if (wrong.isEmpty()) return Result(true)
            sleeper(20)
        } while (System.currentTimeMillis() < deadline)
        val action = if (expectStopped) "pause" else "resume"
        return Result(false, "Could not $action ${wrong.size} process(es) of the script: the system did not change their state.")
    }

    /** SIGCONT + SIGTERM, then SIGKILL after [graceMs] to anything still alive. */
    fun terminate(root: Int, graceMs: Long = 3_000): Result {
        val members = tree(root)
        if (members.isEmpty()) return Result(true)
        members.forEach { signals.send(it, Signal.CONT) }
        members.forEach { signals.send(it, Signal.TERM) }
        if (waitUntilGone(members, graceMs)) return Result(true)
        val survivors = (members + tree(root)).distinct().filter { isAlive(it) }
        survivors.forEach { signals.send(it, Signal.KILL) }
        return if (waitUntilGone(survivors, KILL_WAIT_MS)) Result(true)
        else Result(false, "Some processes did not stop even after SIGKILL.")
    }

    private fun waitUntilGone(pids: List<Int>, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (pids.none { isAlive(it) }) return true
            if (System.currentTimeMillis() >= deadline) return false
            sleeper(25)
        }
    }

    private companion object {
        const val MAX_PASSES = 4
        const val VERIFY_TIMEOUT_MS = 1_500L
        const val KILL_WAIT_MS = 2_000L
    }
}
