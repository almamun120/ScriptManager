package app.scriptmanager.core.util

import java.text.DateFormat
import java.util.Date
import java.util.Locale

object TimeFormat {
    fun dateTime(epochMillis: Long): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMillis))

    /** Time of day for log lines, e.g. 14:03:09. */
    fun clock(epochMillis: Long): String =
        java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(epochMillis))

    /** Formats a duration as e.g. "1h 02m 03s", "4m 05s" or "6s". */
    fun duration(millis: Long): String {
        val totalSeconds = (millis.coerceAtLeast(0L)) / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return when {
            hours > 0 -> String.format(Locale.ROOT, "%dh %02dm %02ds", hours, minutes, seconds)
            minutes > 0 -> String.format(Locale.ROOT, "%dm %02ds", minutes, seconds)
            else -> String.format(Locale.ROOT, "%ds", seconds)
        }
    }
}
