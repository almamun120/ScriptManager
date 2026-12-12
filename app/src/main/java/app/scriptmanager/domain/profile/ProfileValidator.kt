package app.scriptmanager.domain.profile

import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.ProfileDefinition
import app.scriptmanager.domain.model.ValidationIssue
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.domain.variables.VariableParser

object ProfileRules {
    val ID_REGEX = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
    val FILENAME_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
    val ENV_KEY_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    val VARIABLE_NAME_REGEX = Regex("^[a-z_][a-z0-9_]*$")
    val SCRIPT_TYPES = setOf("shell")
    val RESERVED_FILENAMES = setOf("profile.json", "scripts", "resources", "config")
    const val MAX_NAME_LENGTH = 100
    const val MAX_DESCRIPTION_LENGTH = 1000
    const val MAX_CATEGORY_LENGTH = 40
    const val MAX_SCRIPT_CHARS = 1_000_000

    /** True for plain relative paths like "downloads/video"; rejects "..", absolute and backslash paths. */
    fun isSafeRelativePath(path: String): Boolean =
        path.isNotEmpty() &&
            !path.startsWith("/") &&
            !path.contains('\\') &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." }

    /** Builds an ID candidate from a display name. Non-Latin names fall back to [fallback]. */
    fun slugify(name: String, fallback: String = "profile"): String {
        val slug = name.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
            .trim('-')
        return slug.ifEmpty { fallback }
    }
}

object ProfileValidator {

    fun validate(def: ProfileDefinition): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        fun error(field: String, message: String) {
            issues += ValidationIssue(IssueSeverity.ERROR, field, message)
        }
        fun warning(field: String, message: String) {
            issues += ValidationIssue(IssueSeverity.WARNING, field, message)
        }

        if (!ProfileRules.ID_REGEX.matches(def.id)) {
            error("id", "ID must be 1-64 characters: lower-case letters, digits, '_' or '-', starting with a letter or digit.")
        }
        if (def.name.isBlank()) error("name", "Name is required.")
        if (def.name.length > ProfileRules.MAX_NAME_LENGTH) {
            error("name", "Name is longer than ${ProfileRules.MAX_NAME_LENGTH} characters.")
        }
        if (def.description.length > ProfileRules.MAX_DESCRIPTION_LENGTH) {
            error("description", "Description is longer than ${ProfileRules.MAX_DESCRIPTION_LENGTH} characters.")
        }
        def.category?.let {
            if (it.length > ProfileRules.MAX_CATEGORY_LENGTH) {
                error("category", "Category is longer than ${ProfileRules.MAX_CATEGORY_LENGTH} characters.")
            }
        }
        if (def.scriptType !in ProfileRules.SCRIPT_TYPES) {
            error("script_type", "Unsupported script type '${def.scriptType}'. Supported: ${ProfileRules.SCRIPT_TYPES.joinToString()}.")
        }
        if (!ProfileRules.FILENAME_REGEX.matches(def.scriptFilename)) {
            error("script_filename", "Script file name may only contain letters, digits, '.', '_' and '-' (max 64).")
        } else if (def.scriptFilename in ProfileRules.RESERVED_FILENAMES) {
            error("script_filename", "'${def.scriptFilename}' is a reserved name.")
        }
        if (def.scriptContent.length > ProfileRules.MAX_SCRIPT_CHARS) {
            error("script", "Script is larger than ${ProfileRules.MAX_SCRIPT_CHARS} characters.")
        }

        when (def.workingDir.mode) {
            WorkingDirMode.APP_PRIVATE, WorkingDirMode.APP_EXTERNAL -> {
                def.workingDir.subPath?.let {
                    if (!ProfileRules.isSafeRelativePath(it)) {
                        error("working_directory", "Sub folder must be a relative path without '..' or '\\'.")
                    }
                }
            }
            WorkingDirMode.SAF -> {
                val uri = def.workingDir.safUri
                if (uri.isNullOrBlank() || !uri.startsWith("content://")) {
                    error("working_directory", "Choose a folder for the SAF working directory.")
                }
            }
        }

        def.env.keys.forEach { key ->
            if (!ProfileRules.ENV_KEY_REGEX.matches(key)) {
                error("env", "Invalid environment variable name '$key'.")
            } else if (key == "PATH") {
                warning("env", "PATH is managed by the app and will be overridden at run time.")
            }
        }

        val seen = mutableSetOf<String>()
        def.variables.forEach { variable ->
            if (!ProfileRules.VARIABLE_NAME_REGEX.matches(variable.name)) {
                error("variables", "Invalid variable name '${variable.name}' (use lower-case letters, digits and '_').")
            } else if (!seen.add(variable.name)) {
                error("variables", "Duplicate variable name '${variable.name}'.")
            }
        }
        if (issues.none { it.field == "variables" }) {
            issues += VariableParser.parse(def.variables).issues
        }
        return issues
    }
}
