package app.scriptmanager.domain.variables

/** The 22 supported controls. [json] is the value of the "type" field in a variable definition. */
enum class ControlType(
    val json: String,
    val hasOptions: Boolean = false,
    /** False for controls that only display something or trigger an action. */
    val producesValue: Boolean = true,
    val secret: Boolean = false
) {
    TEXT("text"),
    MULTILINE("multiline"),
    PASSWORD("password", secret = true),
    SECRET("secret", secret = true),
    NUMBER("number"),
    DECIMAL("decimal"),
    DROPDOWN("dropdown", hasOptions = true),
    RADIO("radio", hasOptions = true),
    CHECKBOX("checkbox"),
    SWITCH("switch"),
    SLIDER("slider"),
    RANGE_SLIDER("range_slider"),
    FILE_PICKER("file_picker"),
    FOLDER_PICKER("folder_picker"),
    DATE_PICKER("date_picker"),
    TIME_PICKER("time_picker"),
    COLOR_PICKER("color_picker"),
    BUTTON("button", producesValue = false),
    READ_ONLY("read_only", producesValue = false),
    INFO("info", producesValue = false),
    MULTI_SELECT("multi_select", hasOptions = true),
    SEGMENTED("segmented", hasOptions = true);

    val isTextLike: Boolean
        get() = this == TEXT || this == MULTILINE || this == PASSWORD || this == SECRET

    val isNumeric: Boolean
        get() = this == NUMBER || this == DECIMAL || this == SLIDER || this == RANGE_SLIDER

    companion object {
        fun fromJson(name: String): ControlType? = entries.firstOrNull { it.json == name }
    }
}
