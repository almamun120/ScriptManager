package app.scriptmanager

import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.RawVariable
import app.scriptmanager.domain.profile.FormParsing
import app.scriptmanager.domain.profile.ProfileRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormParsingTest {

    @Test
    fun parsesArgsOnePerLine() {
        assertEquals(listOf("-a", "b c"), FormParsing.parseArgs("-a\r\n\nb c\n"))
    }

    @Test
    fun parsesEnvSkippingCommentsAndKeepingEqualsInValue() {
        val parsed = FormParsing.parseEnv("# comment\nA=1\n\nB=x=y\n")
        assertTrue(parsed.issues.isEmpty())
        assertEquals(mapOf("A" to "1", "B" to "x=y"), parsed.env)
    }

    @Test
    fun reportsBadEnvLines() {
        val parsed = FormParsing.parseEnv("novalue\n1BAD=x")
        assertEquals(2, parsed.issues.size)
        assertTrue(parsed.issues.all { it.severity == IssueSeverity.ERROR })
    }

    @Test
    fun blankVariablesMeansNone() {
        val parsed = FormParsing.parseVariables("  ")
        assertTrue(parsed.variables.isEmpty())
        assertTrue(parsed.issues.isEmpty())
    }

    @Test
    fun parsesVariablesArray() {
        val parsed = FormParsing.parseVariables("""[{"name":"url","type":"text"}]""")
        assertTrue(parsed.issues.isEmpty())
        assertEquals("url", parsed.variables.single().name)
    }

    @Test
    fun rejectsInvalidVariablesJson() {
        assertFalse(FormParsing.parseVariables("{").issues.isEmpty())
        assertFalse(FormParsing.parseVariables("""[1]""").issues.isEmpty())
        assertFalse(FormParsing.parseVariables("""[{"type":"text"}]""").issues.isEmpty())
    }

    @Test
    fun variablesRoundTrip() {
        val vars = listOf(RawVariable("a", """{"name":"a","type":"text"}"""))
        val again = FormParsing.parseVariables(FormParsing.formatVariables(vars))
        assertEquals(listOf("a"), again.variables.map { it.name })
    }

    @Test
    fun slugifyAndPathRules() {
        assertEquals("my-profile-1", ProfileRules.slugify("My Profile #1"))
        assertEquals("profile", ProfileRules.slugify("বাংলা"))
        assertTrue(ProfileRules.isSafeRelativePath("downloads/video"))
        assertFalse(ProfileRules.isSafeRelativePath("../x"))
        assertFalse(ProfileRules.isSafeRelativePath("/abs"))
        assertFalse(ProfileRules.isSafeRelativePath("a//b"))
        assertFalse(ProfileRules.isSafeRelativePath("a\\b"))
    }
}
