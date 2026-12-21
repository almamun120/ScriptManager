package app.scriptmanager.domain.script

/**
 * Turns {{NAME}} into the form variable NAME, passed as one argument and left out when empty.
 * {{*NAME}} is split at spaces into several arguments. Values are never pasted into the script text,
 * so they cannot run as commands. Unknown names stay as written.
 */
object CommandTemplate {
    private val PLACEHOLDER = Regex("\\{\\{(\\*?)([A-Za-z_][A-Za-z0-9_]*)\\}\\}")

    fun apply(script: String, names: Set<String>, prefix: String): String =
        PLACEHOLDER.replace(script) { match ->
            val (star, name) = match.destructured
            val variable = prefix + name
            when {
                name !in names -> match.value
                star.isEmpty() -> "\${$variable:+\"\$$variable\"}"
                else -> "\$$variable"
            }
        }
}
