package app.scriptmanager.core.util

import java.util.Locale

object ByteFormat {
    fun size(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(Locale.ROOT, "%.1f %s", value, units[unit])
    }

    fun speed(bytesPerSecond: Long): String = size(bytesPerSecond) + "/s"
}
