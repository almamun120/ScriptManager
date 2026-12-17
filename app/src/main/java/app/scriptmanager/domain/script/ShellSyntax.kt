package app.scriptmanager.domain.script

enum class ShellTokenKind { COMMENT, STRING, VARIABLE, KEYWORD }

data class ShellToken(val start: Int, val end: Int, val kind: ShellTokenKind)

data class ShellScan(val tokens: List<ShellToken>, val unterminatedQuoteAt: Int?)

/**
 * A small shell scanner for syntax highlighting and validation. It knows comments, single and double
 * quotes, $variables and the keywords that start a command. It is not a full shell parser.
 */
object ShellSyntax {
    val OPENERS_IF = setOf("if")
    val OPENERS_LOOP = setOf("for", "while", "until")
    val OPENERS_CASE = setOf("case")

    private val KEYWORDS = setOf(
        "if", "then", "else", "elif", "fi", "for", "while", "until", "do", "done", "case", "esac",
        "function", "return", "exit", "break", "continue", "export", "local", "set", "unset", "shift",
        "trap", "readonly", "eval", "exec"
    )
    private val BEFORE_COMMAND_WORDS = setOf("then", "do", "else", "elif", "if", "while", "until", "time")

    fun scan(text: String): ShellScan {
        val tokens = ArrayList<ShellToken>()
        var unterminated: Int? = null
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '\\' -> i += 2
                c == '#' && isWordStart(text, i) -> {
                    val end = text.indexOf('\n', i).let { if (it < 0) n else it }
                    tokens += ShellToken(i, end, ShellTokenKind.COMMENT)
                    i = end
                }
                c == '\'' -> {
                    val close = text.indexOf('\'', i + 1)
                    if (close < 0) {
                        if (unterminated == null) unterminated = i
                        tokens += ShellToken(i, n, ShellTokenKind.STRING)
                        i = n
                    } else {
                        tokens += ShellToken(i, close + 1, ShellTokenKind.STRING)
                        i = close + 1
                    }
                }
                c == '"' -> {
                    var j = i + 1
                    var closed = false
                    while (j < n) {
                        if (text[j] == '\\') {
                            j += 2
                            continue
                        }
                        if (text[j] == '"') {
                            closed = true
                            break
                        }
                        j++
                    }
                    if (!closed) {
                        if (unterminated == null) unterminated = i
                        tokens += ShellToken(i, n, ShellTokenKind.STRING)
                        i = n
                    } else {
                        tokens += ShellToken(i, j + 1, ShellTokenKind.STRING)
                        i = j + 1
                    }
                }
                c == '$' -> {
                    val end = variableEnd(text, i)
                    if (end > i + 1) tokens += ShellToken(i, end, ShellTokenKind.VARIABLE)
                    i = maxOf(end, i + 1)
                }
                c.isLetter() || c == '_' -> {
                    var j = i + 1
                    while (j < n && (text[j].isLetterOrDigit() || text[j] == '_')) j++
                    val word = text.substring(i, j)
                    if (word in KEYWORDS && isStandaloneWord(text, i, j) && atCommandPosition(text, i)) {
                        tokens += ShellToken(i, j, ShellTokenKind.KEYWORD)
                    }
                    i = j
                }
                else -> i++
            }
        }
        return ShellScan(tokens, unterminated)
    }

    private fun isWordStart(text: String, index: Int): Boolean {
        if (index == 0) return true
        val prev = text[index - 1]
        return prev.isWhitespace() || prev == ';' || prev == '&' || prev == '|' || prev == '('
    }

    private fun isStandaloneWord(text: String, start: Int, end: Int): Boolean {
        val before = if (start > 0) text[start - 1] else ' '
        val after = if (end < text.length) text[end] else ' '
        fun glue(c: Char) = c == '-' || c == '.' || c == '/' || c == '=' || c == '$' || c == ':'
        return !glue(before) && !glue(after)
    }

    private fun variableEnd(text: String, dollar: Int): Int {
        val n = text.length
        val next = dollar + 1
        if (next >= n) return next
        return when {
            text[next] == '{' -> text.indexOf('}', next).let { if (it < 0) n else it + 1 }
            text[next].isLetter() || text[next] == '_' -> {
                var j = next + 1
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '_')) j++
                j
            }
            text[next].isDigit() || text[next] in "@*#?!$-" -> next + 1
            else -> next
        }
    }

    /** True when a command could start here: line start, after ; & | ( ) { ! or after then/do/else/... */
    private fun atCommandPosition(text: String, index: Int): Boolean {
        var j = index - 1
        while (j >= 0 && (text[j] == ' ' || text[j] == '\t')) j--
        if (j < 0) return true
        if (text[j] in "\n;&|({)!") return true
        var k = j
        while (k >= 0 && (text[k].isLetter() || text[k] == '_')) k--
        val word = text.substring(k + 1, j + 1)
        return word in BEFORE_COMMAND_WORDS && (k < 0 || !text[k].let { it == '-' || it == '.' || it == '/' })
    }
}
