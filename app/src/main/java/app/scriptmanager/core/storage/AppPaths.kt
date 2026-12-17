package app.scriptmanager.core.storage

import android.content.Context
import java.io.File

/**
 * Central place for every app-private directory. Nothing else builds paths by hand.
 */
class AppPaths(context: Context) {
    private val root: File = context.applicationContext.filesDir

    val binDir: File = File(root, "bin")
    val scriptsDir: File = File(root, "scripts")
    val logsDir: File = File(root, "logs")
    val tmpDir: File = File(root, "tmp")
    val downloadsDir: File = File(root, "downloads")
    val workDirsRoot: File = File(root, "workdirs")

    /** Installed packages: bin/pkgs/<package>/<version>/ */
    val binPackagesDir: File = File(binDir, "pkgs")

    /** One tiny launcher script per installed binary. This directory is what scripts get on PATH. */
    val binShimDir: File = File(binDir, "current")
    val binStagingDir: File = File(binDir, ".staging")
    val binDownloadsDir: File = File(downloadsDir, "binaries")
    val manifestCacheFile: File = File(binDir, "manifest-cache.json")

    fun profileWorkDir(profileId: String): File = File(workDirsRoot, profileId)

    /** Persistent HOME of a profile (tool caches live here, not in the working directory). */
    fun profileHome(profileId: String): File = File(File(root, "home"), profileId)

    val runsDir: File = File(tmpDir, "runs")

    /** Creates the directory layout. Call from a background thread. */
    fun ensureLayout() {
        listOf(binDir, binPackagesDir, binShimDir, binStagingDir, binDownloadsDir, scriptsDir, logsDir, tmpDir, downloadsDir, workDirsRoot).forEach { it.mkdirs() }
    }

    fun describe(): List<Pair<String, String>> = listOf(
        "Binaries" to binDir.absolutePath,
        "Scripts" to scriptsDir.absolutePath,
        "Logs" to logsDir.absolutePath,
        "Temporary files" to tmpDir.absolutePath,
        "Downloads" to downloadsDir.absolutePath,
        "Working directories" to workDirsRoot.absolutePath
    )
}
