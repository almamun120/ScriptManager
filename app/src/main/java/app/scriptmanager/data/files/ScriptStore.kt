package app.scriptmanager.data.files

import app.scriptmanager.domain.profile.ProfileRules
import java.io.File
import java.io.IOException

/**
 * Stores every profile's files under `<root>/<profileId>/`:
 * the script (`main.sh`) plus optional `scripts/`, `resources/` and `config/` folders.
 */
class ScriptStore(private val root: File) {

    fun profileDir(id: String): File {
        require(ProfileRules.ID_REGEX.matches(id)) { "Invalid profile id: $id" }
        return File(root, id)
    }

    fun scriptPath(id: String, filename: String): File = scriptFile(id, filename)

    private fun scriptFile(id: String, filename: String): File {
        require(ProfileRules.FILENAME_REGEX.matches(filename)) { "Invalid script file name: $filename" }
        return File(profileDir(id), filename)
    }

    @Throws(IOException::class)
    fun writeScript(id: String, filename: String, content: String) {
        val target = scriptFile(id, filename)
        val dir = target.parentFile ?: throw IOException("No parent directory")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.path}")
        val tmp = File(dir, ".$filename.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("Cannot write ${target.name}")
        }
    }

    fun readScript(id: String, filename: String): String? {
        val file = scriptFile(id, filename)
        return if (file.isFile) file.readText(Charsets.UTF_8) else null
    }

    fun deleteScript(id: String, filename: String) {
        scriptFile(id, filename).delete()
    }

    fun delete(id: String) {
        profileDir(id).deleteRecursively()
    }

    /** Copies the whole profile folder. */
    @Throws(IOException::class)
    fun copyProfileDir(fromId: String, toId: String) {
        val source = profileDir(fromId)
        val target = profileDir(toId)
        if (!source.isDirectory) return
        if (!source.copyRecursively(target, overwrite = false)) throw IOException("Copy failed")
    }

    /** Replaces the profile folder with [staging] (used by import). */
    @Throws(IOException::class)
    fun replaceProfileDir(id: String, staging: File) {
        val target = profileDir(id)
        target.deleteRecursively()
        target.parentFile?.mkdirs()
        if (!staging.renameTo(target)) {
            if (!staging.copyRecursively(target, overwrite = true)) throw IOException("Cannot install imported files")
            staging.deleteRecursively()
        }
    }

    /** All regular files of the profile as (relative path with '/', file), skipping hidden temp files. */
    fun listFiles(id: String): List<Pair<String, File>> {
        val dir = profileDir(id)
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") }
            .map { it.relativeTo(dir).invariantSeparatorsPath to it }
            .sortedBy { it.first }
            .toList()
    }
}
