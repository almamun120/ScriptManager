package app.scriptmanager.domain.script

data class ScriptIssue(val line: Int, val message: String, val isError: Boolean)

/**
 * Heuristic checks that run while editing. They catch the usual mistakes (unclosed quotes,
 * if/fi, loop/done and case/esac mismatches) and warn about bash-only syntax, because the script
 * runs with BusyBox ash or the Android system shell, never with bash. They are not a full parser.
 */
object ShellValidator {
    private val bashisms = listOf(
        Regex("""\[\[""") to "[[ ... ]] is bash-only. Use [ ... ] or case.",
        Regex("""<<<""") to "Here-strings (<<<) are bash-only.",
        Regex("""^\s*function\s+\w+""") to "The 'function name' form is bash-only. Use name() { ... }.",
        Regex("""\w=\(""") to "Arrays are bash-only.",
        Regex("""^\s*source\s""") to "'source' is bash-only. Use '. file'.",
        Regex("""\$\{[^}]*(//|\^\^|,,)""") to "This parameter expansion is bash-only."
    )

    fun validate(text: String): List<ScriptIssue> {
        if (text.isBlank()) return listOf(ScriptIssue(1, "The script is empty.", true))
        val issues = ArrayList<ScriptIssue>()
        val scan = ShellSyntax.scan(text)

        scan.unterminatedQuoteAt?.let {
            issues += ScriptIssue(lineOf(text, it), "Unclosed quote.", true)
        }

        val keywords = scan.tokens.filter { it.kind == ShellTokenKind.KEYWORD }
            .map { text.substring(it.start, it.end) to lineOf(text, it.start) }
        balance(keywords, ShellSyntax.OPENERS_IF, setOf("fi"), "if", "fi", issues)
        balance(keywords, ShellSyntax.OPENERS_LOOP, setOf("done"), "for/while/until", "done", issues)
        balance(keywords, ShellSyntax.OPENERS_CASE, setOf("esac"), "case", "esac", issues)

        // Bash-only syntax. A per-line check is enough for a warning; whole-line comments are skipped.
        text.lines().forEachIndexed { index, rawLine ->
            if (rawLine.trimStart().startsWith("#")) return@forEachIndexed
            bashisms.forEach { (regex, message) ->
                if (regex.containsMatchIn(rawLine)) issues += ScriptIssue(index + 1, message, false)
            }
        }
        return issues.distinct().sortedWith(compareBy({ !it.isError }, { it.line }))
    }

    private fun balance(
        keywords: List<Pair<String, Int>>,
        openers: Set<String>,
        closers: Set<String>,
        openName: String,
        closeName: String,
        issues: MutableList<ScriptIssue>
    ) {
        val opens = keywords.filter { it.first in openers }
        val closes = keywords.filter { it.first in closers }
        when {
            opens.size > closes.size -> issues += ScriptIssue(
                opens[closes.size].second,
                "'$openName' without matching '$closeName' (${opens.size} opened, ${closes.size} closed).",
                true
            )
            closes.size > opens.size -> issues += ScriptIssue(
                closes[opens.size].second,
                "'$closeName' without matching '$openName' (${opens.size} opened, ${closes.size} closed).",
                true
            )
        }
    }

    private fun lineOf(text: String, index: Int): Int =
        1 + text.substring(0, index.coerceIn(0, text.length)).count { it == '\n' }
}
