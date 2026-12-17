package app.scriptmanager.data.execution

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.net.URLConnection

class StagingException(message: String) : Exception(message)

/**
 * A SAF tree/document URI is not a Linux path. Scripts therefore work on app-private copies:
 * chosen files are copied in before the run, and files a script writes into a staged folder are
 * copied to the chosen folder afterwards.
 */
class SafStaging(private val context: Context) {

    data class SyncResult(val copied: Int, val failed: Int)

    @Throws(StagingException::class)
    fun copyFileIn(uriString: String, targetDir: File, maxBytes: Long): File {
        val uri = Uri.parse(uriString)
        val document = DocumentFile.fromSingleUri(context, uri)
        val name = safeName(document?.name ?: "file")
        targetDir.mkdirs()
        val target = File(targetDir, name)
        try {
            context.contentResolver.openInputStream(uri)?.use { input -> copyLimited(input, target, maxBytes) }
                ?: throw StagingException("Cannot open the selected file.")
        } catch (e: IOException) {
            throw StagingException("Cannot read the selected file: ${e.message}")
        } catch (e: SecurityException) {
            throw StagingException("Access to the selected file was lost. Choose it again.")
        }
        return target
    }

    @Throws(StagingException::class)
    fun copyTreeIn(treeUri: String, targetDir: File, maxFiles: Int, maxBytes: Long) {
        val root = try {
            DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
        } catch (e: IllegalArgumentException) {
            null
        }
        if (root == null || !root.isDirectory) throw StagingException("The selected folder is not available. Choose it again.")
        val budget = longArrayOf(maxBytes)
        val count = intArrayOf(0)
        try {
            copyDirIn(root, targetDir, maxFiles, budget, count)
        } catch (e: IOException) {
            throw StagingException("Cannot read the selected folder: ${e.message}")
        } catch (e: SecurityException) {
            throw StagingException("Access to the selected folder was lost. Choose it again.")
        }
    }

    private fun copyDirIn(dir: DocumentFile, target: File, maxFiles: Int, budget: LongArray, count: IntArray) {
        target.mkdirs()
        for (child in dir.listFiles()) {
            val name = safeName(child.name ?: continue)
            if (child.isDirectory) {
                copyDirIn(child, File(target, name), maxFiles, budget, count)
            } else if (child.isFile) {
                count[0]++
                if (count[0] > maxFiles) throw StagingException("The folder has more than $maxFiles files. Pick a smaller folder or use direction \"out\".")
                val destination = File(target, name)
                context.contentResolver.openInputStream(child.uri)?.use { input ->
                    val written = copyLimited(input, destination, budget[0])
                    budget[0] -= written
                }
            }
        }
    }

    /** Copies files of [sourceDir] modified at or after [modifiedSince] into the chosen tree. */
    fun syncTreeOut(sourceDir: File, treeUri: String, modifiedSince: Long): SyncResult {
        val root = try {
            DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
        } catch (e: IllegalArgumentException) {
            null
        }
        if (root == null || !root.isDirectory || !root.canWrite()) return SyncResult(0, 1)
        var copied = 0
        var failed = 0
        sourceDir.walkTopDown().filter { it.isFile && it.lastModified() >= modifiedSince }.forEach { file ->
            try {
                var parent: DocumentFile = root
                val parts = file.relativeTo(sourceDir).invariantSeparatorsPath.split('/')
                for (segment in parts.dropLast(1)) {
                    parent = parent.findFile(segment)?.takeIf { it.isDirectory } ?: parent.createDirectory(segment)
                        ?: throw IOException("Cannot create folder $segment")
                }
                val name = parts.last()
                val existing = parent.findFile(name)
                val destination = existing ?: parent.createFile(
                    URLConnection.guessContentTypeFromName(name) ?: "application/octet-stream", name
                ) ?: throw IOException("Cannot create $name")
                context.contentResolver.openOutputStream(destination.uri, "wt")?.use { output ->
                    file.inputStream().use { it.copyTo(output) }
                } ?: throw IOException("Cannot write $name")
                copied++
            } catch (e: IOException) {
                failed++
            } catch (e: SecurityException) {
                failed++
            }
        }
        return SyncResult(copied, failed)
    }

    private fun copyLimited(input: java.io.InputStream, target: File, limit: Long): Long {
        target.parentFile?.mkdirs()
        var total = 0L
        target.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) throw StagingException("The selected file or folder is larger than the allowed ${limit / (1024 * 1024)} MB.")
                output.write(buffer, 0, read)
            }
        }
        return total
    }

    private fun safeName(name: String): String =
        name.replace('/', '_').replace('\\', '_').trim().ifEmpty { "file" }.let { if (it == "." || it == "..") "_" else it }
}
