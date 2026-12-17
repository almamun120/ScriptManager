package app.scriptmanager.data.execution

import app.scriptmanager.core.storage.AppPaths
import app.scriptmanager.data.binaries.InstallException
import app.scriptmanager.data.db.BinaryDao
import app.scriptmanager.domain.model.BinaryId
import app.scriptmanager.domain.model.BinaryStatus
import java.io.File

/**
 * Chooses the shell that runs a profile's script:
 *  1. BusyBox ash, when the BusyBox package is installed through the Binary Manager;
 *  2. otherwise the Android system shell (/system/bin/sh, mksh), which exists on every device.
 * Bash is never assumed.
 */
class ScriptRuntime(private val paths: AppPaths, private val binaryDao: BinaryDao) {

    data class Shell(val command: List<String>, val label: String)

    suspend fun resolve(): Shell {
        val busybox = File(paths.binShimDir, BinaryId.BUSYBOX.commandName)
        if (busybox.isFile && binaryDao.get(BinaryId.BUSYBOX.commandName)?.status == BinaryStatus.INSTALLED.name) {
            return Shell(listOf(busybox.absolutePath, "sh"), "BusyBox ash")
        }
        val system = File("/system/bin/sh")
        if (system.canExecute()) return Shell(listOf(system.path), "Android system shell")
        throw InstallException("No shell is available. Install the BusyBox package in the Binaries screen.")
    }
}
