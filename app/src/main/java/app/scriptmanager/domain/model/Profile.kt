package app.scriptmanager.domain.model

enum class WorkingDirMode { APP_PRIVATE, APP_EXTERNAL, SAF }

/**
 * Where a profile runs.
 * - APP_PRIVATE / APP_EXTERNAL: [subPath] is an optional relative sub folder of the profile's work directory.
 * - SAF: [safUri] is a persisted tree URI; the script runs in a staging directory (Phase 6).
 */
data class WorkingDirSpec(
    val mode: WorkingDirMode = WorkingDirMode.APP_PRIVATE,
    val subPath: String? = null,
    val safUri: String? = null
)

/** A variable definition kept as raw JSON until the dynamic UI (Phase 4) interprets it. */
data class RawVariable(val name: String, val json: String)

data class ProfileDefinition(
    val id: String,
    val name: String,
    val description: String = "",
    val icon: String = "terminal",
    val scriptType: String = "shell",
    val scriptFilename: String = "main.sh",
    val scriptContent: String = "",
    val workingDir: WorkingDirSpec = WorkingDirSpec(),
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val category: String? = null,
    val enabled: Boolean = true,
    val variables: List<RawVariable> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

enum class IssueSeverity { ERROR, WARNING }

data class ValidationIssue(
    val severity: IssueSeverity,
    val field: String,
    val message: String
)
