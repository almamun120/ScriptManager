package app.scriptmanager.domain.profile

import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.RawVariable
import app.scriptmanager.domain.model.ValidationIssue
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Converts the editor's plain-text fields to and from structured values. */
object FormParsing {

    data class EnvParse(val env: Map<String, String>, val issues: List<ValidationIssue>)
    data class VariablesParse(val variables: List<RawVariable>, val issues: List<ValidationIssue>)

    fun parseArgs(text: String): List<String> =
        text.lines().map { it.trimEnd('\r') }.filter { it.isNotEmpty() }

    fun formatArgs(args: List<String>): String = args.joinToString("\n")

    /** One KEY=VALUE per line. Blank lines and lines starting with '#' are ignored. */
    fun parseEnv(text: String): EnvParse {
        val env = linkedMapOf<String, String>()
        val issues = mutableListOf<ValidationIssue>()
        text.lines().forEachIndexed { index, rawLine ->
            val line = rawLine.trimEnd('\r')
            if (line.isBlank() || line.trimStart().startsWith("#")) return@forEachIndexed
            val eq = line.indexOf('=')
            if (eq <= 0) {
                issues += ValidationIssue(IssueSeverity.ERROR, "env", "Line ${index + 1}: expected KEY=VALUE.")
                return@forEachIndexed
            }
            val key = line.substring(0, eq).trim()
            if (!ProfileRules.ENV_KEY_REGEX.matches(key)) {
                issues += ValidationIssue(IssueSeverity.ERROR, "env", "Line ${index + 1}: invalid name '$key'.")
                return@forEachIndexed
            }
            env[key] = line.substring(eq + 1)
        }
        return EnvParse(env, issues)
    }

    fun formatEnv(env: Map<String, String>): String = env.entries.joinToString("\n") { "${it.key}=${it.value}" }

    /** Variables are a JSON array of objects, each with a string "name". Blank text means no variables. */
    fun parseVariables(text: String): VariablesParse {
        if (text.isBlank()) return VariablesParse(emptyList(), emptyList())
        val array = try {
            JSONArray(text)
        } catch (e: JSONException) {
            return VariablesParse(
                emptyList(),
                listOf(ValidationIssue(IssueSeverity.ERROR, "variables", "Variables must be a valid JSON array: ${e.message}"))
            )
        }
        val variables = mutableListOf<RawVariable>()
        val issues = mutableListOf<ValidationIssue>()
        for (i in 0 until array.length()) {
            val obj = array.opt(i) as? JSONObject
            if (obj == null) {
                issues += ValidationIssue(IssueSeverity.ERROR, "variables", "Item ${i + 1} must be a JSON object.")
                continue
            }
            val name = obj.opt("name") as? String
            if (name == null) {
                issues += ValidationIssue(IssueSeverity.ERROR, "variables", "Item ${i + 1} needs a string \"name\".")
                continue
            }
            variables += RawVariable(name, obj.toString())
        }
        return VariablesParse(variables, issues)
    }

    fun formatVariables(variables: List<RawVariable>): String {
        if (variables.isEmpty()) return ""
        val array = JSONArray()
        variables.forEach { array.put(JSONObject(it.json)) }
        return array.toString(2)
    }
}
