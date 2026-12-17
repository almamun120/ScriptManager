package app.scriptmanager

import app.scriptmanager.domain.script.ScriptTemplates
import app.scriptmanager.domain.script.ShellSyntax
import app.scriptmanager.domain.script.ShellTokenKind
import app.scriptmanager.domain.script.ShellValidator
import app.scriptmanager.domain.script.TextSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellScriptToolsTest {
    private fun kinds(text: String) = ShellSyntax.scan(text).tokens.map { it.kind to text.substring(it.start, it.end) }

    @Test
    fun highlightsCommentsStringsVariablesAndKeywords() {
        val tokens = kinds("if [ -n \"\$A\" ]; then echo 'x' # note\nfi")
        assertTrue(ShellTokenKind.KEYWORD to "if" in tokens)
        assertTrue(ShellTokenKind.KEYWORD to "then" in tokens)
        assertTrue(ShellTokenKind.KEYWORD to "fi" in tokens)
        assertTrue(ShellTokenKind.STRING to "'x'" in tokens)
        assertTrue(ShellTokenKind.COMMENT to "# note" in tokens)
    }

    @Test
    fun keywordsInsideStringsAndArgumentsAreNotKeywords() {
        assertTrue(kinds("echo \"if then fi\"").none { it.first == ShellTokenKind.KEYWORD })
        assertTrue(kinds("echo if").none { it.first == ShellTokenKind.KEYWORD })
        assertTrue(kinds("ls my-if-file").none { it.first == ShellTokenKind.KEYWORD })
    }

    @Test
    fun hashInsideAWordIsNotAComment() {
        assertTrue(kinds("echo a#b").none { it.first == ShellTokenKind.COMMENT })
        assertTrue(kinds("echo a #b").any { it.first == ShellTokenKind.COMMENT })
    }

    @Test
    fun variableForms() {
        val text = "echo \$HOME \${VAR_url} \$1 \$?"
        val vars = kinds(text).filter { it.first == ShellTokenKind.VARIABLE }.map { it.second }
        assertEquals(listOf("\$HOME", "\${VAR_url}", "\$1", "\$?"), vars)
    }

    @Test
    fun validScriptHasNoErrors() {
        val script = "#!/bin/sh\nset -eu\nfor f in a b; do\n  if [ -n \"\$f\" ]; then echo \"\$f\"; fi\ndone\ncase \$1 in\n  x) echo x ;;\nesac\n"
        assertTrue(ShellValidator.validate(script).none { it.isError })
    }

    @Test
    fun detectsUnbalancedBlocksWithLineNumbers() {
        val issues = ShellValidator.validate("echo a\nif true; then\n  echo b\n")
        val error = issues.single { it.isError }
        assertEquals(2, error.line)
        assertTrue(error.message.contains("'if'"))

        assertTrue(ShellValidator.validate("echo a\ndone\n").any { it.isError && it.message.contains("'done'") })
        assertTrue(ShellValidator.validate("case x in\n x) echo ;;\n").any { it.isError && it.message.contains("esac") })
    }

    @Test
    fun detectsUnclosedQuoteAndEmptyScript() {
        assertTrue(ShellValidator.validate("echo \"abc\n").any { it.isError && it.message.contains("quote") })
        assertTrue(ShellValidator.validate("   \n").single().isError)
    }

    @Test
    fun warnsAboutBashOnlySyntaxButNotInComments() {
        val warnings = ShellValidator.validate("if [[ -n \$a ]]; then echo; fi\n# [[ comment ]]\n")
        assertTrue(warnings.any { !it.isError && it.line == 1 })
        assertFalse(warnings.any { it.line == 2 })
    }

    @Test
    fun findAllAndNext() {
        assertEquals(listOf(0..1, 3..4), TextSearch.findAll("abxab", "ab", false))
        assertEquals(listOf(0..1, 3..4), TextSearch.findAll("abxAB", "ab", true))
        assertEquals(listOf(0..1), TextSearch.findAll("abxAB", "ab", false))
        assertTrue(TextSearch.findAll("abc", "", true).isEmpty())
        assertEquals(3..4, TextSearch.findNext("abxab", "ab", false, 1))
        assertEquals(0..1, TextSearch.findNext("abxab", "ab", false, 4)) // wraps around
        assertNull(TextSearch.findNext("abc", "z", false, 0))
    }

    @Test
    fun replaceAllAndRange() {
        val result = TextSearch.replaceAll("a.b.c", ".", "--", false)
        assertEquals("a--b--c", result.text)
        assertEquals(2, result.count)
        assertEquals(0, TextSearch.replaceAll("abc", "z", "y", false).count)
        assertEquals("aXc", TextSearch.replaceRange("abc", 1..1, "X"))
    }

    @Test
    fun templatesAreUniqueAndValid() {
        val names = ScriptTemplates.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
        ScriptTemplates.all.forEach { template ->
            assertNotNull(template.content)
            assertTrue("template ${template.name} has errors", ShellValidator.validate(template.content).none { it.isError })
            assertFalse("template ${template.name} uses bash-only syntax", ShellValidator.validate(template.content).isNotEmpty())
        }
    }
}
