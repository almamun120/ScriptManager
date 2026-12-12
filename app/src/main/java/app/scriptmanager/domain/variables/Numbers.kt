package app.scriptmanager.domain.variables

import kotlin.math.abs
import kotlin.math.roundToLong

object Numbers {
    /** 5.0 -> "5", 1.5 -> "1.5". Rounds to 6 decimals to hide floating point noise from sliders. */
    fun canonical(value: Double): String {
        val rounded = (value * 1_000_000.0).roundToLong() / 1_000_000.0
        return if (rounded % 1.0 == 0.0 && abs(rounded) < 1e15) rounded.toLong().toString() else rounded.toString()
    }
}

object DateTimeRules {
    private val DATE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")
    private val TIME = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
    private val COLOR = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")

    fun isValidDate(value: String): Boolean {
        val match = DATE.matchEntire(value) ?: return false
        val year = match.groupValues[1].toInt()
        val month = match.groupValues[2].toInt()
        val day = match.groupValues[3].toInt()
        if (month !in 1..12 || year < 1) return false
        val leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
        val days = when (month) {
            2 -> if (leap) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        return day in 1..days
    }

    fun isValidTime(value: String): Boolean = TIME.matches(value)

    fun isValidColor(value: String): Boolean = COLOR.matches(value)
}
