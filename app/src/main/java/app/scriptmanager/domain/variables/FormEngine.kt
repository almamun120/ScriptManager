package app.scriptmanager.domain.variables

/**
 * Pure logic behind the generated forms: defaults, conditional visibility/enablement,
 * validation, layout and the environment handed to scripts. No Android dependencies.
 *
 * Dependency semantics: a condition sees the *effective* value of the variable it refers to.
 * If that variable is itself hidden, its effective value is empty, so hiding a parent also
 * affects everything that depends on it. Hidden variables are not validated and not exported.
 */
object FormEngine {
    const val ENV_PREFIX = "VAR_"

    data class FieldState(val visible: Boolean, val enabled: Boolean)
    data class FormError(val name: String, val message: String)
    data class FormSection(val title: String?, val variables: List<VariableDef>)

    fun defaultValue(def: VariableDef): String = when (def.control) {
        ControlType.CHECKBOX, ControlType.SWITCH -> def.defaultValue ?: "false"
        ControlType.SLIDER -> def.defaultValue ?: Numbers.canonical(def.min ?: 0.0)
        ControlType.RANGE_SLIDER ->
            def.defaultValue ?: (Numbers.canonical(def.min ?: 0.0) + "," + Numbers.canonical(def.max ?: 0.0))
        else -> def.defaultValue.orEmpty()
    }

    /** Starting values: stored value, else default. Secret values are never restored from storage. */
    fun initialValues(defs: List<VariableDef>, stored: Map<String, String>): Map<String, String> {
        val values = linkedMapOf<String, String>()
        defs.filter { it.control.producesValue }.forEach { def ->
            values[def.name] = if (def.isSecret) defaultValue(def) else stored[def.name] ?: defaultValue(def)
        }
        return values
    }

    fun evaluate(defs: List<VariableDef>, values: Map<String, String>): Map<String, FieldState> {
        val evaluator = Evaluator(defs.associateBy { it.name }, values)
        return defs.associate { it.name to evaluator.stateOf(it.name) }
    }

    private class Evaluator(private val byName: Map<String, VariableDef>, private val values: Map<String, String>) {
        private val visibleCache = HashMap<String, Boolean>()
        private val inProgress = HashSet<String>()

        fun stateOf(name: String): FieldState {
            val def = byName[name] ?: return FieldState(visible = false, enabled = false)
            val visible = isVisible(name)
            val enabled = visible && (def.enabledIf?.let { eval(it) } ?: true)
            return FieldState(visible, enabled)
        }

        private fun isVisible(name: String): Boolean {
            visibleCache[name]?.let { return it }
            val def = byName[name] ?: return false
            if (!inProgress.add(name)) return false // cycle guard; the parser rejects cycles
            val result = def.visibleIf?.let { eval(it) } ?: true
            inProgress.remove(name)
            visibleCache[name] = result
            return result
        }

        private fun effective(name: String): String = if (isVisible(name)) values[name].orEmpty() else ""

        private fun eval(condition: Condition): Boolean = when (condition) {
            is Condition.Compare -> ConditionLogic.test(condition.op, effective(condition.variable), condition.values)
            is Condition.AllOf -> condition.items.all { eval(it) }
            is Condition.AnyOf -> condition.items.any { eval(it) }
            is Condition.Negation -> !eval(condition.item)
        }
    }

    /** Returns an error message or null. Blank values are only an error for required variables. */
    fun validateValue(def: VariableDef, value: String): String? {
        val control = def.control
        if (!control.producesValue) return null
        val isBoolean = control == ControlType.CHECKBOX || control == ControlType.SWITCH
        if (isBoolean) {
            if (value != "true" && value != "false" && value.isNotEmpty()) return "Must be true or false."
            return if (def.required && value != "true") "Must be enabled." else null
        }
        if (value.isBlank()) return if (def.required) "This field is required." else null

        return when (control) {
            ControlType.TEXT, ControlType.MULTILINE, ControlType.PASSWORD, ControlType.SECRET -> validateText(def, value)
            ControlType.NUMBER -> {
                val number = value.toLongOrNull() ?: return "Enter a whole number."
                validateRange(def, number.toDouble())
            }
            ControlType.DECIMAL, ControlType.SLIDER -> {
                val number = value.toDoubleOrNull() ?: return "Enter a number."
                validateRange(def, number)
            }
            ControlType.RANGE_SLIDER -> {
                val parts = value.split(',')
                val lo = parts.getOrNull(0)?.toDoubleOrNull()
                val hi = parts.getOrNull(1)?.toDoubleOrNull()
                if (parts.size != 2 || lo == null || hi == null) "Enter two numbers: low,high."
                else if (lo > hi) "Low value is greater than high value."
                else validateRange(def, lo) ?: validateRange(def, hi)
            }
            ControlType.DROPDOWN, ControlType.RADIO, ControlType.SEGMENTED ->
                if (def.options.any { it.value == value }) null else "Choose one of the listed options."
            ControlType.MULTI_SELECT -> {
                val allowed = def.options.map { it.value }.toSet()
                if (value.split(',').all { it in allowed }) null else "Contains an option that is not available."
            }
            ControlType.DATE_PICKER -> if (DateTimeRules.isValidDate(value)) null else "Use the format yyyy-MM-dd."
            ControlType.TIME_PICKER -> if (DateTimeRules.isValidTime(value)) null else "Use the format HH:mm."
            ControlType.COLOR_PICKER -> if (DateTimeRules.isValidColor(value)) null else "Use a color like #1B6EF3."
            else -> null
        }
    }

    private fun validateText(def: VariableDef, value: String): String? {
        val rules = def.validation
        rules.minLength?.let { if (value.length < it) return "At least $it characters." }
        rules.maxLength?.let { if (value.length > it) return "At most $it characters." }
        rules.regex?.let { pattern ->
            if (!Regex(pattern).matches(value)) return rules.regexMessage ?: "Does not match the required format."
        }
        return null
    }

    private fun validateRange(def: VariableDef, number: Double): String? {
        def.min?.let { if (number < it) return "Must be at least ${Numbers.canonical(it)}." }
        def.max?.let { if (number > it) return "Must be at most ${Numbers.canonical(it)}." }
        return null
    }

    /** Validates every visible variable. Hidden variables are skipped. */
    fun validateForRun(defs: List<VariableDef>, values: Map<String, String>): List<FormError> {
        val states = evaluate(defs, values)
        return defs.filter { it.control.producesValue && states[it.name]?.visible == true }
            .mapNotNull { def ->
                validateValue(def, values[def.name] ?: defaultValue(def))?.let { FormError(def.name, it) }
            }
    }

    /** Environment for the script: VAR_<name> for every visible value-producing variable. */
    fun toEnvironment(defs: List<VariableDef>, values: Map<String, String>): Map<String, String> {
        val states = evaluate(defs, values)
        val env = linkedMapOf<String, String>()
        defs.filter { it.control.producesValue && states[it.name]?.visible == true }.forEach { def ->
            val raw = values[def.name] ?: defaultValue(def)
            val value = when (def.control) {
                ControlType.CHECKBOX, ControlType.SWITCH -> if (raw == "true") "true" else "false"
                else -> raw
            }
            env[ENV_PREFIX + def.name] = value
            if (def.control == ControlType.RANGE_SLIDER) {
                val parts = raw.split(',')
                env[ENV_PREFIX + def.name + "_min"] = parts.getOrNull(0).orEmpty()
                env[ENV_PREFIX + def.name + "_max"] = parts.getOrNull(1).orEmpty()
            }
        }
        return env
    }

    /** Names of environment variables whose values must be masked in logs. */
    fun secretEnvironmentNames(defs: List<VariableDef>): Set<String> =
        defs.filter { it.isSecret && it.control.producesValue }.map { ENV_PREFIX + it.name }.toSet()

    /** Non-blank values of visible secret variables, for masking in log output. */
    fun secretValues(defs: List<VariableDef>, values: Map<String, String>): List<String> {
        val states = evaluate(defs, values)
        return defs.filter { it.isSecret && states[it.name]?.visible == true }
            .mapNotNull { values[it.name]?.takeIf { v -> v.isNotBlank() } }
    }

    fun applyButton(defs: List<VariableDef>, values: Map<String, String>, action: ButtonAction): Map<String, String> {
        val result = LinkedHashMap(values)
        if (action.reset) {
            defs.filter { it.control.producesValue }.forEach { result[it.name] = defaultValue(it) }
        }
        action.set.forEach { (name, value) -> result[name] = value }
        return result
    }

    fun resetAll(defs: List<VariableDef>): Map<String, String> = initialValues(defs, emptyMap())

    /** Sorts by "order" (then declaration order) and groups by "group" in order of first appearance. */
    fun layout(defs: List<VariableDef>): List<FormSection> {
        val sorted = defs.sortedWith(compareBy<VariableDef> { it.order }.thenBy { it.index })
        val groups = LinkedHashMap<String?, MutableList<VariableDef>>()
        sorted.forEach { groups.getOrPut(it.group) { mutableListOf() } += it }
        return groups.map { (title, variables) -> FormSection(title, variables) }
    }
}
