package app.scriptmanager.data.repository

import app.scriptmanager.data.db.HistoryDao
import app.scriptmanager.data.db.VariableValueEntity
import app.scriptmanager.data.db.ProfileDao
import app.scriptmanager.data.files.PackageException
import app.scriptmanager.data.files.ProfilePackage
import app.scriptmanager.data.files.ScriptStore
import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.ProfileDefinition
import app.scriptmanager.domain.model.ProfileSummary
import app.scriptmanager.domain.model.RawVariable
import app.scriptmanager.domain.model.ValidationIssue
import app.scriptmanager.domain.profile.ProfileRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

sealed interface SaveResult {
    data class Success(val id: String) : SaveResult
    data class Failure(val issues: List<ValidationIssue>) : SaveResult
}

sealed interface DeleteResult {
    data object Deleted : DeleteResult
    data object ActiveRun : DeleteResult
    data object NotFound : DeleteResult
}

enum class ConflictPolicy { NEW_ID, REPLACE }

data class ImportOptions(
    val conflict: ConflictPolicy = ConflictPolicy.NEW_ID,
    val category: String? = null
)

data class ImportInspection(val preview: ProfilePackage.Preview, val conflict: Boolean)

sealed interface ImportResult {
    data class Success(val id: String, val name: String) : ImportResult
    data class Failure(val issues: List<ValidationIssue>) : ImportResult
}

class ProfileRepository(
    private val dao: ProfileDao,
    private val historyDao: HistoryDao,
    private val scripts: ScriptStore,
    private val tmpDir: File,
    private val clock: () -> Long = System::currentTimeMillis
) {
    val profiles: Flow<List<ProfileSummary>> = dao.observeAll().map { rows -> rows.map { it.toSummary() } }

    suspend fun load(id: String): ProfileDefinition? = withContext(Dispatchers.IO) {
        val entity = dao.getById(id) ?: return@withContext null
        val variables = dao.getVariables(id).map { RawVariable(it.name, it.definitionJson) }
        entity.toDefinition(variables, scripts.readScript(id, entity.scriptFilename).orEmpty())
    }

    suspend fun loadValues(id: String): Map<String, String> = withContext(Dispatchers.IO) {
        dao.getValues(id).mapNotNull { row -> row.value?.let { row.name to it } }.toMap()
    }

    suspend fun saveValues(id: String, values: Map<String, String>) = withContext(Dispatchers.IO) {
        dao.replaceValues(id, values.map { (name, value) -> VariableValueEntity(id, name, value) })
    }

    /** Creates a profile; the ID is derived from the name and made unique. */
    suspend fun create(def: ProfileDefinition): SaveResult = withContext(Dispatchers.IO) {
        persist(def.copy(id = uniqueId(ProfileRules.slugify(def.name))), existing = null)
    }

    suspend fun update(def: ProfileDefinition): SaveResult = withContext(Dispatchers.IO) {
        val existing = dao.getById(def.id)
            ?: return@withContext SaveResult.Failure(listOf(error("id", "This profile no longer exists.")))
        persist(def, existing)
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        dao.setEnabled(id, enabled, clock())
    }

    suspend fun duplicate(id: String): String? = withContext(Dispatchers.IO) {
        val source = load(id) ?: return@withContext null
        val newId = uniqueId(source.id.take(55) + "-copy")
        val now = clock()
        try {
            scripts.copyProfileDir(id, newId)
        } catch (e: IOException) {
            scripts.delete(newId)
            return@withContext null
        }
        val copy = source.copy(
            id = newId,
            name = source.name.take(ProfileRules.MAX_NAME_LENGTH - 7) + " (copy)",
            createdAt = now,
            updatedAt = now
        )
        dao.save(copy.toEntity(), copy.toVariableEntities())
        newId
    }

    /** Deletes the profile and its stored files. Files in its working directory are kept. */
    suspend fun delete(id: String): DeleteResult = withContext(Dispatchers.IO) {
        if (dao.getById(id) == null) return@withContext DeleteResult.NotFound
        if (historyDao.activeCountFor(id) > 0) return@withContext DeleteResult.ActiveRun
        dao.deleteById(id)
        scripts.delete(id)
        DeleteResult.Deleted
    }

    suspend fun export(id: String, out: OutputStream): Boolean = withContext(Dispatchers.IO) {
        val def = load(id) ?: return@withContext false
        ProfilePackage.export(def, scripts.listFiles(id), out)
        true
    }

    fun newImportTempFile(): File {
        tmpDir.mkdirs()
        return File.createTempFile("import-", ".zip", tmpDir)
    }

    suspend fun inspectPackage(file: File): ImportInspection = withContext(Dispatchers.IO) {
        val preview = ProfilePackage.inspect(file)
        val id = preview.definition?.id
        ImportInspection(preview, conflict = id != null && ProfileRules.ID_REGEX.matches(id) && dao.countById(id) > 0)
    }

    suspend fun importPackage(file: File, options: ImportOptions): ImportResult = withContext(Dispatchers.IO) {
        val preview = ProfilePackage.inspect(file)
        val def = preview.definition
        if (preview.hasErrors || def == null) {
            return@withContext ImportResult.Failure(preview.allIssues.filter { it.severity == IssueSeverity.ERROR })
        }
        val existing = dao.getById(def.id)
        val replace = existing != null && options.conflict == ConflictPolicy.REPLACE
        if (replace && historyDao.activeCountFor(def.id) > 0) {
            return@withContext ImportResult.Failure(listOf(error("package", "The existing profile is running. Stop it before replacing it.")))
        }
        val targetId = if (existing == null || replace) def.id else uniqueId(def.id.take(60))

        val staging = File(tmpDir, "import-" + UUID.randomUUID())
        try {
            ProfilePackage.extract(file, def, staging)
        } catch (e: PackageException) {
            staging.deleteRecursively()
            return@withContext ImportResult.Failure(listOf(error("package", e.message ?: "Invalid package.")))
        } catch (e: IOException) {
            staging.deleteRecursively()
            return@withContext ImportResult.Failure(listOf(error("package", "Could not unpack the package: ${e.message}")))
        }

        val keep = existing?.takeIf { replace }
        val now = clock()
        val finalDef = def.copy(
            id = targetId,
            category = options.category?.trim()?.ifBlank { null } ?: def.category,
            enabled = keep?.enabled ?: true,
            workingDir = keep?.workingDirSpec() ?: def.workingDir,
            createdAt = keep?.createdAt ?: now,
            updatedAt = now
        )
        try {
            scripts.replaceProfileDir(targetId, staging)
        } catch (e: IOException) {
            staging.deleteRecursively()
            return@withContext ImportResult.Failure(listOf(error("package", "Could not store the imported files: ${e.message}")))
        }
        try {
            dao.save(finalDef.toEntity(), finalDef.toVariableEntities())
        } catch (e: Exception) {
            if (keep == null) scripts.delete(targetId)
            return@withContext ImportResult.Failure(listOf(error("package", "Could not save the profile: ${e.message}")))
        }
        ImportResult.Success(targetId, finalDef.name)
    }

    private suspend fun persist(def: ProfileDefinition, existing: app.scriptmanager.data.db.ProfileEntity?): SaveResult {
        val now = clock()
        val full = def.copy(createdAt = existing?.createdAt ?: now, updatedAt = now)
        val errors = app.scriptmanager.domain.profile.ProfileValidator.validate(full)
            .filter { it.severity == IssueSeverity.ERROR }
        if (errors.isNotEmpty()) return SaveResult.Failure(errors)
        try {
            scripts.writeScript(full.id, full.scriptFilename, full.scriptContent)
        } catch (e: IOException) {
            return SaveResult.Failure(listOf(error("script", "Could not save the script: ${e.message}")))
        }
        dao.save(full.toEntity(), full.toVariableEntities())
        if (existing != null && existing.scriptFilename != full.scriptFilename) {
            scripts.deleteScript(full.id, existing.scriptFilename)
        }
        return SaveResult.Success(full.id)
    }

    private suspend fun uniqueId(base: String): String {
        var candidate = base
        var n = 2
        while (dao.countById(candidate) > 0) {
            candidate = "$base-$n"
            n++
        }
        return candidate
    }

    private fun error(field: String, message: String) = ValidationIssue(IssueSeverity.ERROR, field, message)
}
