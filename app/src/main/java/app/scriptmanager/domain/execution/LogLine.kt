package app.scriptmanager.domain.execution

enum class LogStream(val code: Char) {
    STDOUT('O'),
    STDERR('E'),

    /** Messages written by the app itself (start, exit code, copy results). */
    SYSTEM('S');

    companion object {
        fun fromCode(code: Char): LogStream? = entries.firstOrNull { it.code == code }
    }
}

data class LogLine(val timestamp: Long, val stream: LogStream, val text: String)

/** Log files hold one line per entry: `<epoch millis> TAB <O|E|S> TAB <text>`. */
object LogFormat {
    fun encode(line: LogLine): String = "${line.timestamp}\t${line.stream.code}\t${line.text}"

    fun decode(raw: String): LogLine? {
        val first = raw.indexOf('\t')
        if (first <= 0) return null
        val second = raw.indexOf('\t', first + 1)
        if (second != first + 2) return null
        val timestamp = raw.substring(0, first).toLongOrNull() ?: return null
        val stream = LogStream.fromCode(raw[first + 1]) ?: return null
        return LogLine(timestamp, stream, raw.substring(second + 1))
    }
}

/** Replaces secret values with *** so they never reach the log or the screen. */
class SecretMasker(secrets: Collection<String>) {
    private val values = secrets.filter { it.length >= MIN_LENGTH }.distinct().sortedByDescending { it.length }

    fun mask(text: String): String {
        var result = text
        for (secret in values) {
            if (result.contains(secret)) result = result.replace(secret, "***")
        }
        return result
    }

    companion object {
        /** Very short secrets would mask unrelated text; they are not masked. */
        const val MIN_LENGTH = 3
    }
}
