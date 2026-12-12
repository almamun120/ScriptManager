package app.scriptmanager.data.profile

import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.ProfileDefinition
import app.scriptmanager.domain.model.RawVariable
import app.scriptmanager.domain.model.ValidationIssue
import app.scriptmanager.domain.model.WorkingDirMode
import app.scriptmanager.domain.model.WorkingDirSpec
import app.scriptmanager.domain.profile.ProfileValidator
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * profile.json, schema version 1.
 *
 * {
 *   "schema_version": 1,
 *   "profile": { "id", "name", "description", "icon", "script_type", "category" },
 *   "working_directory": "downloads"  |  { "mode": "APP_PRIVATE", "path": "downloads" },
 *   "script": { "filename": "main.sh", "content": "optional inline script" },
 *   "env": { "KEY": "value" },
 *   "args": [ "..." ],
 *   "variables": [ { "name": "...", "type": "...", ... } ]
 * }
 *
 * Unknown fields are ignored (forward compatibility). Packages never carry SAF URIs or
 * absolute paths: the working directory in a package is only a relative sub folder.
 */
object ProfileJson {
    const val SCHEMA_VERSION = 1

    data class ParseResult(
        val definition: ProfileDefinition?,
        val issues: List<ValidationIssue>
    ) {
        val hasErrors: Boolean
            get() = definition == null || issues.any { it.severity == IssueSeverity.ERROR }
    }

    private fun failure(field: String, message: String) =
        ParseResult(null, listOf(ValidationIssue(IssueSeverity.ERROR, field, message)))

    fun parse(text: String): ParseResult {
        val root = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return failure("profile.json", "Not valid JSON: ${e.message}")
        }
        if (!root.has("schema_version")) return failure("schema_version", "Missing schema_version.")
        val version = root.optInt("schema_version", -1)
        if (version != SCHEMA_VERSION) {
            return failure(
                "schema_version",
                "Unsupported schema_version ${root.opt("schema_version")}; this app supports version $SCHEMA_VERSION."
            )
        }
        val profile = root.optJSONObject("profile") ?: return failure("profile", "Missing 'profile' object.")

        val issues = mutableListOf<ValidationIssue>()
        fun error(field: String, message: String) {
            issues += ValidationIssue(IssueSeverity.ERROR, field, message)
        }
        fun warning(field: String, message: String) {
            issues += ValidationIssue(IssueSeverity.WARNING, field, message)
        }

        var subPath: String? = null
        when (val wd = root.opt("working_directory")) {
            null -> Unit
            JSONObject.NULL -> Unit
            is String -> subPath = wd.ifBlank { null }
            is JSONObject -> {
                subPath = wd.optString("path", "").ifBlank { null }
                val mode = wd.optString("mode", "APP_PRIVATE")
                if (mode != "APP_PRIVATE") {
                    warning("working_directory", "Working directory mode '$mode' is not portable; the app-private directory is used instead.")
                }
            }
            else -> error("working_directory", "working_directory must be a string or an object.")
        }

        val script = root.optJSONObject("script")
        val env = linkedMapOf<String, String>()
        root.optJSONObject("env")?.let { obj ->
            obj.keys().forEach { key -> env[key] = obj.opt(key)?.toString().orEmpty() }
        }
        val args = mutableListOf<String>()
        root.optJSONArray("args")?.let { arr ->
            for (i in 0 until arr.length()) args += arr.optString(i)
        }
        val variables = mutableListOf<RawVariable>()
        root.optJSONArray("variables")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.opt(i) as? JSONObject
                if (obj == null) {
                    error("variables", "variables[$i] must be an object.")
                } else {
                    variables += RawVariable(obj.optString("name", ""), obj.toString())
                }
            }
        }

        val definition = ProfileDefinition(
            id = profile.optString("id", "").trim(),
            name = profile.optString("name", "").trim(),
            description = profile.optString("description", ""),
            icon = profile.optString("icon", "terminal").ifBlank { "terminal" },
            scriptType = profile.optString("script_type", "shell"),
            scriptFilename = script?.optString("filename", "main.sh") ?: "main.sh",
            scriptContent = script?.optString("content", "") ?: "",
            workingDir = WorkingDirSpec(WorkingDirMode.APP_PRIVATE, subPath, null),
            args = args,
            env = env,
            category = profile.optString("category", "").trim().ifBlank { null },
            variables = variables
        )
        return ParseResult(definition, issues + ProfileValidator.validate(definition))
    }

    /** Serializes a profile for export. Script content is stored as a separate file, not inline. */
    fun toJson(def: ProfileDefinition): String {
        val profile = JSONObject()
            .put("id", def.id)
            .put("name", def.name)
            .put("description", def.description)
            .put("icon", def.icon)
            .put("script_type", def.scriptType)
        def.category?.let { profile.put("category", it) }

        val workingDirectory = JSONObject().put("mode", "APP_PRIVATE")
        def.workingDir.subPath?.let { workingDirectory.put("path", it) }

        val variables = JSONArray()
        def.variables.forEach { variables.put(JSONObject(it.json)) }

        return JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("profile", profile)
            .put("working_directory", workingDirectory)
            .put("script", JSONObject().put("filename", def.scriptFilename))
            .put("env", JSONObject(def.env))
            .put("args", JSONArray(def.args))
            .put("variables", variables)
            .toString(2)
    }
}
