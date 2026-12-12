package app.scriptmanager.data.binaries

import app.scriptmanager.domain.binaries.ManifestPackage
import app.scriptmanager.domain.binaries.PackageFormat
import app.scriptmanager.domain.profile.ProfileRules
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.zip.ZipFile

class InstallException(message: String) : Exception(message)

/**
 * Unpacks a verified package into an (empty) directory. Never call this before the checksum
 * has been verified. Entry names and sizes are checked while extracting.
 */
object ArchiveInstaller {
    const val MAX_ENTRIES = 5000
    const val MAX_ENTRY_BYTES = 1024L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024

    @Throws(IOException::class, InstallException::class)
    fun install(pkg: ManifestPackage, archive: File, targetDir: File) {
        if (!targetDir.isDirectory && !targetDir.mkdirs()) throw IOException("Cannot create ${targetDir.path}")
        when (pkg.format) {
            PackageFormat.ZIP -> unzip(archive, targetDir)
            PackageFormat.RAW -> {
                val destination = File(targetDir, pkg.provides.single().path)
                archive.copyTo(destination, overwrite = true)
            }
        }
        markExecutables(pkg, targetDir)
    }

    /** Checks that every promised file exists and marks it executable. Also used after moving a directory. */
    @Throws(InstallException::class)
    fun markExecutables(pkg: ManifestPackage, dir: File) {
        (pkg.provides.map { it.path } + pkg.executables).forEach { relative ->
            val file = File(dir, relative)
            if (!file.isFile) throw InstallException("The package is missing '$relative'.")
            if (!file.setExecutable(true, false) && !file.canExecute()) {
                throw InstallException("Cannot mark '$relative' as executable.")
            }
        }
    }

    private fun unzip(archive: File, targetDir: File) {
        val rootPath = targetDir.canonicalFile.path + File.separator
        var total = 0L
        ZipFile(archive).use { zip ->
            val entries = Collections.list(zip.entries())
            if (entries.size > MAX_ENTRIES) throw InstallException("The package contains too many files.")
            for (entry in entries) {
                val name = entry.name.trimEnd('/')
                if (!ProfileRules.isSafeRelativePath(name)) throw InstallException("Unsafe path in package: ${entry.name}")
                val target = File(targetDir, name)
                if (!target.canonicalFile.path.startsWith(rootPath)) throw InstallException("Unsafe path in package: ${entry.name}")
                if (entry.isDirectory) {
                    target.mkdirs()
                    continue
                }
                target.parentFile?.mkdirs()
                var entryBytes = 0L
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            entryBytes += read
                            total += read
                            if (entryBytes > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                                throw InstallException("The package is too large when unpacked.")
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }
}
