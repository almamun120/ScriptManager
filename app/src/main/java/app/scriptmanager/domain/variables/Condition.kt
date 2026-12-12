package app.scriptmanager.domain.variables

enum class CompareOp(val json: String) {
    EQ("eq"), NE("ne"), GT("gt"), GTE("gte"), LT("lt"), LTE("lte"),
    IN("in"), CONTAINS("contains"), EMPTY("empty"), NOT_EMPTY("not_empty"), TRUTHY("truthy");

    companion object {
        fun fromJson(name: String): CompareOp? = entries.firstOrNull { it.json == name }
    }
}

/**
 * Condition tree used by "visible_if" and "enabled_if".
 *
 *   {"var":"audio_only"}                                  -> truthy
 *   {"var":"mode","op":"eq","value":"playlist"}
 *   {"all":[ ... ]}  {"any":[ ... ]}  {"not":{ ... }}
 */
sealed interface Condition {
    data class Compare(
        val variable: String,
        val op: CompareOp,
        val values: List<String> = emptyList()
    ) : Condition

    data class AllOf(val items: List<Condition>) : Condition
    data class AnyOf(val items: List<Condition>) : Condition
    data class Negation(val item: Condition) : Condition

    fun references(): Set<String> = when (this) {
        is Compare -> setOf(variable)
        is AllOf -> items.flatMap { it.references() }.toSet()
        is AnyOf -> items.flatMap { it.references() }.toSet()
        is Negation -> item.references()
    }
}

object ConditionLogic {
    fun test(op: CompareOp, actual: String, values: List<String>): Boolean {
        val target = values.firstOrNull().orEmpty()
        return when (op) {
            CompareOp.EQ -> same(actual, target)
            CompareOp.NE -> !same(actual, target)
            CompareOp.GT -> numeric(actual, target) { a, b -> a > b }
            CompareOp.GTE -> numeric(actual, target) { a, b -> a >= b }
            CompareOp.LT -> numeric(actual, target) { a, b -> a < b }
            CompareOp.LTE -> numeric(actual, target) { a, b -> a <= b }
            CompareOp.IN -> values.any { same(actual, it) }
            CompareOp.CONTAINS -> actual.split(',').contains(target) || (target.isNotEmpty() && actual.contains(target))
            CompareOp.EMPTY -> actual.isBlank()
            CompareOp.NOT_EMPTY -> actual.isNotBlank()
            CompareOp.TRUTHY -> truthy(actual)
        }
    }

    private fun same(a: String, b: String): Boolean {
        val x = a.toDoubleOrNull()
        val y = b.toDoubleOrNull()
        return if (x != null && y != null) x == y else a == b
    }

    private fun numeric(a: String, b: String, compare: (Double, Double) -> Boolean): Boolean {
        val x = a.toDoubleOrNull() ?: return false
        val y = b.toDoubleOrNull() ?: return false
        return compare(x, y)
    }

    private fun truthy(value: String): Boolean {
        if (value.isBlank() || value == "false") return false
        val number = value.toDoubleOrNull()
        return number == null || number != 0.0
    }
}
