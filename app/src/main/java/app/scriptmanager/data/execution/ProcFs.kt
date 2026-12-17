package app.scriptmanager.data.execution

import java.io.File

/** What the process manager needs from /proc. [state] is the single letter from /proc/<pid>/stat (R, S, D, T, Z ...). */
data class ProcStat(val pid: Int, val parentPid: Int, val state: Char)

interface ProcFs {
    /** Null when the process does not exist. */
    fun stat(pid: Int): ProcStat?
    fun allPids(): List<Int>
}

object ProcStatParser {
    /** Parses "123 (name with ) and spaces) S 1 ..." by splitting at the LAST ')'. */
    fun parse(line: String): ProcStat? {
        val open = line.indexOf('(')
        val close = line.lastIndexOf(')')
        if (open < 0 || close < open) return null
        val pid = line.substring(0, open).trim().toIntOrNull() ?: return null
        val rest = line.substring(close + 1).trim().split(' ')
        val state = rest.getOrNull(0)?.firstOrNull() ?: return null
        val parent = rest.getOrNull(1)?.toIntOrNull() ?: return null
        return ProcStat(pid, parent, state)
    }
}

class RealProcFs(private val root: File = File("/proc")) : ProcFs {
    override fun stat(pid: Int): ProcStat? = try {
        ProcStatParser.parse(File(root, "$pid/stat").readText())
    } catch (e: java.io.IOException) {
        null
    }

    override fun allPids(): List<Int> = root.list()?.mapNotNull { it.toIntOrNull() }.orEmpty()
}
