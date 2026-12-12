package app.scriptmanager.data.files

import app.scriptmanager.data.profile.ProfileJson
import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.ProfileDefinition
import app.scriptmanager.domain.model.ValidationIssue
import app.scriptmanager.domain.profile.ProfileRules
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class PackageException(message: String) : Exception(message)

/**
 * Portable profile package (ZIP):
 *
 *   profile.json            schema v1 metadata
 *   main.sh                 the script named in profile.json
 *   scripts/ resources/ config/   optional extra files
 *
 * Packages are never executed on import. Entry names are checked against path traversal and
 * sizes are enforced while copying (declared sizes in a ZIP cannot be trusted).
 */
object ProfilePackage {
    const val PROFILE_JSON = "profile.json"
    const val MAX_ENTRIES = 500
    const val MAX_TOTAL_BYTES = 50L * 1024 * 1024
    const val MAX_ENTRY_BYTES = 20L * 1024 * 1024
    private const val MAX_JSON_BYTES = 1024 * 1024
    private val EXTRA_DIRS = setOf("scripts", "resources", "config")

    data class Preview(
        val parse: ProfileJson.ParseResult,
        val extraFiles: List<String>,
        val packageIssues: List<ValidationIssue>
    ) {
        val definition: ProfileDefinition? get() = parse.definition
        val allIssues: List<ValidationIssue> get() = parse.issues + packageIssues
        val hasErrors: Boolean
            get() = parse.hasErrors || packageIssues.any { it.severity == IssueSeverity.ERROR }
    }

    private fun issue(severity: IssueSeverity, field: String, message: String) =
        ValidationIssue(severity, field, message)

    private fun failedPreview(message: String) = Preview(
        ProfileJson.ParseResult(null, emptyList()),
        emptyList(),
        listOf(issue(IssueSeverity.ERROR, "package", message))
    )

    private fun isSafeEntryName(name: String): Boolean = ProfileRules.isSafeRelativePath(name.trimEnd('/'))

    /** Reads and validates the package without writing anything to disk. */
    fun inspect(zipFile: File): Preview {
        val zip = try {
            ZipFile(zipFile)
        } catch (e: IOException) {
            return failedPreview("This file is not a valid ZIP package.")
        }
        return zip.use {
            val entries = Collections.list(zip.entries())
            if (entries.size > MAX_ENTRIES) {
                return@use failedPreview("The package has more than $MAX_ENTRIES files.")
            }
            val issues = mutableListOf<ValidationIssue>()
            entries.filter { !isSafeEntryName(it.name) }.forEach {
                issues += issue(IssueSeverity.ERROR, "package", "Unsafe path in package: ${it.name}")
            }
            val declaredTotal = entries.sumOf { it.size.coerceAtLeast(0L) }
            if (declaredTotal > MAX_TOTAL_BYTES) {
                issues += issue(IssueSeverity.ERROR, "package", "The package is larger than ${MAX_TOTAL_BYTES / (1024 * 1024)} MB when unpacked.")
            }
            val profileEntry = entries.firstOrNull { it.name == PROFILE_JSON && !it.isDirectory }
                ?: return@use Preview(
                    ProfileJson.ParseResult(null, emptyList()),
                    emptyList(),
                    issues + issue(IssueSeverity.ERROR, "package", "profile.json is missing.")
                )
            val jsonText = try {
                readLimited(zip.getInputStream(profileEntry), MAX_JSON_BYTES).toString(Charsets.UTF_8)
            } catch (e: PackageException) {
                return@use Preview(
                    ProfileJson.ParseResult(null, emptyList()),
                    emptyList(),
                    issues + issue(IssueSeverity.ERROR, "package", e.message ?: "profile.json is too large.")
                )
            }
            val parse = ProfileJson.parse(jsonText)
            val def = parse.definition ?: return@use Preview(parse, emptyList(), issues)

            val scriptEntry = entries.firstOrNull { !it.isDirectory && it.name == def.scriptFilename }
            if (scriptEntry == null && def.scriptContent.isEmpty()) {
                issues += issue(IssueSeverity.ERROR, "script", "Script file '${def.scriptFilename}' is missing from the package.")
            }
            val extras = mutableListOf<String>()
            entries.filter { !it.isDirectory && it.name != PROFILE_JSON && it.name != def.scriptFilename }
                .filter { isSafeEntryName(it.name) }
                .forEach { entry ->
                    if (entry.name.contains('/') && entry.name.substringBefore('/') in EXTRA_DIRS) {
                        extras += entry.name
                    } else {
                        issues += issue(IssueSeverity.WARNING, "package", "Ignored unexpected file: ${entry.name}")
                    }
                }
            return@use Preview(parse, extras.sorted(), issues)
        }
    }

    /** Extracts the script and extra files into [targetDir]. Throws [PackageException] on any violation. */
    @Throws(IOException::class, PackageException::class)
    fun extract(zipFile: File, def: ProfileDefinition, targetDir: File) {
        if (!targetDir.isDirectory && !targetDir.mkdirs()) throw IOException("Cannot create ${targetDir.path}")
        val rootPath = targetDir.canonicalFile.path + File.separator
        var budget = MAX_TOTAL_BYTES
        ZipFile(zipFile).use { zip ->
            val scriptTarget = File(targetDir, def.scriptFilename)
            val scriptEntry = zip.getEntry(def.scriptFilename)
            if (scriptEntry != null && !scriptEntry.isDirectory) {
                budget -= copyEntry(zip, scriptEntry, scriptTarget, budget)
            } else {
                scriptTarget.writeText(def.scriptContent, Charsets.UTF_8)
            }
            for (entry in Collections.list(zip.entries())) {
                if (entry.isDirectory || entry.name == PROFILE_JSON || entry.name == def.scriptFilename) continue
                if (!isSafeEntryName(entry.name)) throw PackageException("Unsafe path in package: ${entry.name}")
                if (!entry.name.contains('/') || entry.name.substringBefore('/') !in EXTRA_DIRS) continue
                val target = File(targetDir, entry.name)
                if (!target.canonicalFile.path.startsWith(rootPath)) {
                    throw PackageException("Unsafe path in package: ${entry.name}")
                }
                target.parentFile?.mkdirs()
                budget -= copyEntry(zip, entry, target, budget)
            }
        }
    }

    /** Writes profile.json plus every stored file of the profile. */
    @Throws(IOException::class)
    fun export(def: ProfileDefinition, files: List<Pair<String, File>>, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(PROFILE_JSON))
            zip.write(ProfileJson.toJson(def).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            files.filter { it.first != PROFILE_JSON && isSafeEntryName(it.first) }.forEach { (relative, file) ->
                zip.putNextEntry(ZipEntry(relative))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private fun copyEntry(zip: ZipFile, entry: ZipEntry, target: File, budget: Long): Long {
        var total = 0L
        zip.getInputStream(entry).use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_ENTRY_BYTES || total > budget) {
                        throw PackageException("File '${entry.name}' is too large.")
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        return total
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray = input.use {
        val bytes = it.readBytes()
        if (bytes.size > limit) throw PackageException("profile.json is too large.")
        bytes
    }
}
