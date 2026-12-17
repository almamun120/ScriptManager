package app.scriptmanager.domain.variables

/** How a folder_picker's SAF folder is made available to the script (see the execution engine). */
enum class StageDirection(val json: String) {
    /** An empty staging folder is passed; files the script writes are copied to the chosen folder afterwards. */
    OUT("out"),

    /** The chosen folder's files are copied in before the run; nothing is copied back. */
    IN("in"),

    /** Copied in before the run and changed files copied back afterwards. */
    BOTH("both");

    companion object {
        fun fromJson(name: String): StageDirection? = entries.firstOrNull { it.json == name }
    }
}

data class OptionDef(val label: String, val value: String)

data class ValidationRules(
    val regex: String? = null,
    val regexMessage: String? = null,
    val minLength: Int? = null,
    val maxLength: Int? = null
)

/** Action of a button control: set other variables and/or reset everything to defaults first. */
data class ButtonAction(
    val set: Map<String, String> = emptyMap(),
    val reset: Boolean = false
)

/**
 * One parsed variable definition. All values are handled as canonical strings:
 * booleans "true"/"false", numbers without trailing ".0", range sliders "lo,hi",
 * multi-select "a,b", dates "yyyy-MM-dd", times "HH:mm", colors "#RRGGBB".
 */
data class VariableDef(
    val name: String,
    val label: String,
    val description: String?,
    val control: ControlType,
    val defaultValue: String?,
    val placeholder: String?,
    val required: Boolean,
    val min: Double?,
    val max: Double?,
    val step: Double?,
    val options: List<OptionDef>,
    val validation: ValidationRules,
    val visibleIf: Condition?,
    val enabledIf: Condition?,
    val format: String?,
    val prefix: String?,
    val suffix: String?,
    val group: String?,
    val order: Int,
    val secret: Boolean,
    val action: ButtonAction?,
    val index: Int,
    val stageDirection: StageDirection = StageDirection.OUT
) {
    val isSecret: Boolean get() = secret || control.secret

    val dependencies: Set<String>
        get() = (visibleIf?.references().orEmpty()) + (enabledIf?.references().orEmpty())
}
