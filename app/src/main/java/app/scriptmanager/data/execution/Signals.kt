package app.scriptmanager.data.execution

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants

/** Sends POSIX signals. Returns false when the process does not exist (ESRCH) or the signal was refused. */
interface Signals {
    fun send(pid: Int, signal: Signal): Boolean
}

enum class Signal { STOP, CONT, TERM, KILL }

class AndroidSignals : Signals {
    override fun send(pid: Int, signal: Signal): Boolean {
        val number = when (signal) {
            Signal.STOP -> OsConstants.SIGSTOP
            Signal.CONT -> OsConstants.SIGCONT
            Signal.TERM -> OsConstants.SIGTERM
            Signal.KILL -> OsConstants.SIGKILL
        }
        return try {
            Os.kill(pid, number)
            true
        } catch (e: ErrnoException) {
            false
        }
    }
}
