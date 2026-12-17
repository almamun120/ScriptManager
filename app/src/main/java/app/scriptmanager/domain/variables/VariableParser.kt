package app.scriptmanager.domain.variables

import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.RawVariable
import app.scriptmanager.domain.model.ValidationIssue
import app.scriptmanager.domain.profile.ProfileRules
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import java.util.regex.PatternSyntaxException

/**
 * Turns raw variable JSON into typed [VariableDef]s and validates the whole set:
 * field types, control specific rules, defaults, condition references and dependency cycles.
 */
object VariableParser {

    data class Result(val defs: List<VariableDef>, val issues: List<ValidationIssue>) {
        val hasErrors: Boolean get() = issues.any { it.severity == IssueSeverity.ERROR }
    }

    private const val MAX_GROUP_LENGTH = 40

    fun parse(raw: List<RawVariable>): Result {
        val issues = mutableListOf<ValidationIssue>()
        val defs = mutableListOf<VariableDef>()
        val seen = mutableSetOf<String>()
        raw.forEachIndexed { index, variable ->
            if (!seen.add(variable.name)) {
                issues += error(variable.name, "duplicate name.")
                return@forEachIndexed
            }
            parseOne(index, variable, issues)?.let { defs += it }
        }
        checkReferences(defs, issues)
        return Result(defs, issues)
    }

    private fun error(name: String, message: String) =
        ValidationIssue(IssueSeverity.ERROR, "variables", "Variable '$name': $message")

    private fun warning(name: String, message: String) =
        ValidationIssue(IssueSeverity.WARNING, "variables", "Variable '$name': $message")

    private fun parseOne(index: Int, raw: RawVariable, issues: MutableList<ValidationIssue>): VariableDef? {
        val name = raw.name
        val obj = try {
            JSONObject(raw.json)
        } catch (e: JSONException) {
            issues += error(name, "not valid JSON.")
            return null
        }
        var failed = false
        fun err(message: String) {
            failed = true
            issues += error(name, message)
        }

        fun readString(key: String): String? {
            if (!obj.has(key) || obj.isNull(key)) return null
            val value = obj.get(key)
            if (value is String) return value
            err("\"$key\" must be a string.")
            return null
        }
        fun readNumber(key: String): Double? {
            if (!obj.has(key) || obj.isNull(key)) return null
            val value = obj.get(key)
            if (value is Number) return value.toDouble()
            err("\"$key\" must be a number.")
            return null
        }
        fun readBool(key: String): Boolean {
            if (!obj.has(key) || obj.isNull(key)) return false
            val value = obj.get(key)
            if (value is Boolean) return value
            err("\"$key\" must be true or false.")
            return false
        }

        val typeName = readString("type")
        if (typeName == null) {
            err("missing \"type\".")
            return null
        }
        val control = ControlType.fromJson(typeName)
        if (control == null) {
            err("unknown type '$typeName'. Supported: ${ControlType.entries.joinToString { it.json }}.")
            return null
        }

        val label = readString("label")?.takeIf { it.isNotBlank() } ?: name
        val description = readString("description")
        val placeholder = readString("placeholder")
        val prefix = readString("prefix")
        val suffix = readString("suffix")
        val group = readString("group")?.trim()?.takeIf { it.isNotEmpty() }
        if (group != null && group.length > MAX_GROUP_LENGTH) err("group is longer than $MAX_GROUP_LENGTH characters.")
        val required = if (control.producesValue) readBool("required") else false
        val secret = readBool("secret")
        val order = readNumber("order")?.toInt() ?: index

        val min = readNumber("min")
        val max = readNumber("max")
        val step = readNumber("step")
        if (control.isNumeric) {
            if (control == ControlType.SLIDER || control == ControlType.RANGE_SLIDER) {
                if (min == null || max == null) err("\"min\" and \"max\" are required for ${control.json}.")
                else if (min >= max) err("\"min\" must be smaller than \"max\".")
            } else if (min != null && max != null && min > max) {
                err("\"min\" must not be greater than \"max\".")
            }
            if (step != null && step <= 0.0) err("\"step\" must be greater than 0.")
        }

        val format = readString("format")
        if (format != null) {
            try {
                String.format(Locale.ROOT, format, 1.0)
            } catch (e: java.util.IllegalFormatException) {
                err("invalid \"format\" pattern.")
            }
        }

        var validation = ValidationRules()
        obj.optJSONObject("validation")?.let { rules ->
            val regex = rules.optString("regex", "").ifEmpty { null }
            if (regex != null) {
                try {
                    Regex(regex)
                } catch (e: PatternSyntaxException) {
                    err("validation.regex is not a valid regular expression.")
                }
            }
            validation = ValidationRules(
                regex = regex,
                regexMessage = rules.optString("regex_message", "").ifEmpty { null },
                minLength = if (rules.has("min_length")) rules.optInt("min_length") else null,
                maxLength = if (rules.has("max_length")) rules.optInt("max_length") else null
            )
        }

        val options = parseOptions(obj.opt("options"), control, ::err)
        if (control.hasOptions) {
            if (options.isEmpty()) err("${control.json} needs a non-empty \"options\" list.")
            if (options.map { it.value }.toSet().size != options.size) err("option values must be unique.")
            if (control == ControlType.MULTI_SELECT && options.any { it.value.contains(',') }) {
                err("multi_select option values must not contain commas.")
            }
            if (control == ControlType.SEGMENTED && options.size > 5) {
                issues += warning(name, "more than 5 segmented options may not fit on small screens.")
            }
        }

        val defaultValue = if (obj.has("default") && !obj.isNull("default")) {
            canonicalDefault(obj.get("default"), control) ?: run {
                err("\"default\" has the wrong type for ${control.json}.")
                null
            }
        } else null

        var stageDirection = StageDirection.OUT
        readString("direction")?.let { name ->
            if (control != ControlType.FOLDER_PICKER) err("\"direction\" only applies to folder_picker.")
            else StageDirection.fromJson(name)?.let { stageDirection = it } ?: err("direction must be out, in or both.")
        }

        val visibleIf = parseCondition(obj, "visible_if", ::err)
        val enabledIf = parseCondition(obj, "enabled_if", ::err)

        var action: ButtonAction? = null
        if (control == ControlType.BUTTON) {
            val actionObj = obj.optJSONObject("action")
            if (actionObj == null) {
                err("button needs an \"action\".")
            } else {
                val set = linkedMapOf<String, String>()
                actionObj.optJSONObject("set")?.let { setObj ->
                    setObj.keys().forEach { key ->
                        val text = scalarToString(setObj.opt(key))
                        if (text == null) err("action.set.$key must be a string, number or boolean.") else set[key] = text
                    }
                }
                val reset = actionObj.optBoolean("reset", false)
                if (set.isEmpty() && !reset) err("button action needs \"set\" or \"reset\".")
                action = ButtonAction(set, reset)
            }
        }

        if (failed) return null
        val def = VariableDef(
            name = name, label = label, description = description, control = control,
            defaultValue = defaultValue, placeholder = placeholder, required = required,
            min = min, max = max, step = step, options = options, validation = validation,
            visibleIf = visibleIf, enabledIf = enabledIf, format = format, prefix = prefix, suffix = suffix,
            group = group, order = order, secret = secret, action = action, index = index,
            stageDirection = stageDirection
        )
        if (defaultValue != null && control.producesValue) {
            FormEngine.validateValue(def.copy(required = false), defaultValue)?.let {
                issues += error(name, "default is invalid: $it")
                return null
            }
        }
        return def
    }

    private fun scalarToString(value: Any?): String? = when (value) {
        is String -> value
        is Boolean -> value.toString()
        is Number -> Numbers.canonical(value.toDouble())
        else -> null
    }

    private fun canonicalDefault(value: Any, control: ControlType): String? = when (control) {
        ControlType.CHECKBOX, ControlType.SWITCH -> (value as? Boolean)?.toString()
        ControlType.NUMBER, ControlType.DECIMAL, ControlType.SLIDER ->
            (value as? Number)?.let { Numbers.canonical(it.toDouble()) }
        ControlType.RANGE_SLIDER -> (value as? JSONArray)?.takeIf { it.length() == 2 }?.let { array ->
            val lo = array.opt(0) as? Number
            val hi = array.opt(1) as? Number
            if (lo != null && hi != null) Numbers.canonical(lo.toDouble()) + "," + Numbers.canonical(hi.toDouble()) else null
        }
        ControlType.MULTI_SELECT -> when (value) {
            is JSONArray -> (0 until value.length()).map { scalarToString(value.opt(it)) }
                .let { items -> if (items.any { it == null }) null else items.filterNotNull().joinToString(",") }
            is String -> value
            else -> null
        }
        ControlType.BUTTON -> null
        else -> scalarToString(value)
    }

    private fun parseOptions(value: Any?, control: ControlType, err: (String) -> Unit): List<OptionDef> {
        if (!control.hasOptions || value == null || value == JSONObject.NULL) return emptyList()
        val array = value as? JSONArray ?: run {
            err("\"options\" must be an array.")
            return emptyList()
        }
        val result = mutableListOf<OptionDef>()
        for (i in 0 until array.length()) {
            when (val item = array.opt(i)) {
                is JSONObject -> {
                    val optionValue = scalarToString(item.opt("value"))
                    if (optionValue.isNullOrEmpty()) {
                        err("option ${i + 1} needs a non-empty \"value\".")
                    } else {
                        result += OptionDef(item.optString("label", optionValue).ifBlank { optionValue }, optionValue)
                    }
                }
                else -> {
                    val text = scalarToString(item)
                    if (text.isNullOrEmpty()) err("option ${i + 1} is invalid.") else result += OptionDef(text, text)
                }
            }
        }
        return result
    }

    private fun parseCondition(obj: JSONObject, key: String, err: (String) -> Unit): Condition? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return conditionFrom(obj.get(key), key, err)
    }

    private fun conditionFrom(node: Any?, path: String, err: (String) -> Unit): Condition? {
        val obj = node as? JSONObject ?: run {
            err("$path must be an object.")
            return null
        }
        val keys = listOf("all", "any", "not", "var").filter { obj.has(it) }
        if (keys.size != 1) {
            err("$path needs exactly one of: all, any, not, var.")
            return null
        }
        return when (keys.single()) {
            "all", "any" -> {
                val array = obj.opt(keys.single()) as? JSONArray
                if (array == null || array.length() == 0) {
                    err("$path.${keys.single()} must be a non-empty array.")
                    return null
                }
                val items = (0 until array.length()).map { conditionFrom(array.opt(it), "$path.${keys.single()}[$it]", err) }
                if (items.any { it == null }) return null
                if (keys.single() == "all") Condition.AllOf(items.filterNotNull()) else Condition.AnyOf(items.filterNotNull())
            }
            "not" -> conditionFrom(obj.opt("not"), "$path.not", err)?.let { Condition.Negation(it) }
            else -> {
                val variable = obj.opt("var") as? String
                if (variable.isNullOrBlank()) {
                    err("$path.var must be a variable name.")
                    return null
                }
                val opName = obj.opt("op") as? String ?: if (obj.has("value")) "eq" else "truthy"
                val op = CompareOp.fromJson(opName) ?: run {
                    err("$path has unknown op '$opName'.")
                    return null
                }
                val values: List<String> = when {
                    op == CompareOp.EMPTY || op == CompareOp.NOT_EMPTY || op == CompareOp.TRUTHY -> emptyList()
                    !obj.has("value") -> {
                        err("$path needs a \"value\" for op '$opName'.")
                        return null
                    }
                    op == CompareOp.IN -> {
                        val array = obj.opt("value") as? JSONArray
                        if (array == null) {
                            err("$path.value must be an array for op 'in'.")
                            return null
                        }
                        (0 until array.length()).mapNotNull { scalarToString(array.opt(it)) }
                    }
                    else -> listOfNotNull(scalarToString(obj.opt("value"))).also {
                        if (it.isEmpty()) {
                            err("$path.value must be a string, number or boolean.")
                            return null
                        }
                    }
                }
                Condition.Compare(variable, op, values)
            }
        }
    }

    private fun checkReferences(defs: List<VariableDef>, issues: MutableList<ValidationIssue>) {
        val byName = defs.associateBy { it.name }
        defs.forEach { def ->
            def.dependencies.forEach { ref ->
                when {
                    ref == def.name -> issues += error(def.name, "a condition cannot refer to the variable itself.")
                    ref !in byName -> issues += error(def.name, "a condition refers to unknown variable '$ref'.")
                }
            }
            def.action?.set?.keys?.forEach { target ->
                val targetDef = byName[target]
                if (targetDef == null) issues += error(def.name, "button sets unknown variable '$target'.")
                else if (!targetDef.control.producesValue) issues += error(def.name, "button cannot set '$target' (no value).")
            }
        }
        findCycle(defs)?.let { cycle ->
            issues += ValidationIssue(IssueSeverity.ERROR, "variables", "Circular dependency: ${cycle.joinToString(" -> ")}.")
        }
    }

    /** Depth first search over the dependency graph; returns the first cycle found, if any. */
    private fun findCycle(defs: List<VariableDef>): List<String>? {
        val graph = defs.associate { it.name to it.dependencies.filter { ref -> ref != it.name } }
        val state = mutableMapOf<String, Int>() // 1 = visiting, 2 = done
        val path = ArrayDeque<String>()
        fun visit(node: String): List<String>? {
            when (state[node]) {
                2 -> return null
                1 -> return path.dropWhile { it != node } + node
            }
            state[node] = 1
            path.addLast(node)
            for (next in graph[node].orEmpty()) {
                if (next !in graph) continue
                visit(next)?.let { return it }
            }
            path.removeLast()
            state[node] = 2
            return null
        }
        for (name in graph.keys) visit(name)?.let { return it }
        return null
    }
}
