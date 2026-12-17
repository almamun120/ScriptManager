package app.scriptmanager.domain.script

/** Find and replace on plain text. Ranges are character offsets, end inclusive. */
object TextSearch {
    fun findAll(text: String, query: String, ignoreCase: Boolean): List<IntRange> {
        if (query.isEmpty()) return emptyList()
        val result = ArrayList<IntRange>()
        var from = 0
        while (true) {
            val index = text.indexOf(query, from, ignoreCase)
            if (index < 0) break
            result += index until index + query.length
            from = index + query.length
        }
        return result
    }

    /** The first match at or after [from], wrapping around to the start. Null when there is none. */
    fun findNext(text: String, query: String, ignoreCase: Boolean, from: Int): IntRange? {
        if (query.isEmpty()) return null
        val start = from.coerceIn(0, text.length)
        val index = text.indexOf(query, start, ignoreCase).takeIf { it >= 0 }
            ?: text.indexOf(query, 0, ignoreCase).takeIf { it >= 0 }
            ?: return null
        return index until index + query.length
    }

    data class Replaced(val text: String, val count: Int)

    fun replaceAll(text: String, query: String, replacement: String, ignoreCase: Boolean): Replaced {
        val matches = findAll(text, query, ignoreCase)
        if (matches.isEmpty()) return Replaced(text, 0)
        val out = StringBuilder()
        var last = 0
        for (range in matches) {
            out.append(text, last, range.first).append(replacement)
            last = range.last + 1
        }
        out.append(text, last, text.length)
        return Replaced(out.toString(), matches.size)
    }

    /** Replaces one given match. */
    fun replaceRange(text: String, range: IntRange, replacement: String): String =
        text.substring(0, range.first) + replacement + text.substring(range.last + 1)
}
