package app.scriptmanager

import app.scriptmanager.domain.model.IssueSeverity
import app.scriptmanager.domain.model.RawVariable
import app.scriptmanager.domain.variables.Condition
import app.scriptmanager.domain.variables.ControlType
import app.scriptmanager.domain.variables.FormEngine
import app.scriptmanager.domain.variables.VariableParser
import app.scriptmanager.domain.variables.VariableSamples
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VariableParserTest {

    private fun raw(vararg json: String): List<RawVariable> =
        json.map { RawVariable(org.json.JSONObject(it).getString("name"), it) }

    private fun errors(vararg json: String) =
        VariableParser.parse(raw(*json)).issues.filter { it.severity == IssueSeverity.ERROR }.map { it.message }

    @Test
    fun allControlsSampleParsesWithoutErrors() {
        val array = JSONArray(VariableSamples.ALL_CONTROLS)
        val variables = (0 until array.length()).map {
            val obj = array.getJSONObject(it)
            RawVariable(obj.getString("name"), obj.toString())
        }
        val result = VariableParser.parse(variables)
        assertEquals(result.issues.toString(), emptyList<Any>(), result.issues.filter { it.severity == IssueSeverity.ERROR })
        assertEquals(variables.size, result.defs.size)
        assertEquals(ControlType.entries.toSet(), result.defs.map { it.control }.toSet())
    }

    @Test
    fun parsesSpecExampleStyleDefinitions() {
        val result = VariableParser.parse(
            raw(
                """{"name":"quality","label":"Video Quality","type":"dropdown","default":"1080","options":[{"label":"Best","value":"best"},{"label":"1080p","value":"1080"}]}""",
                """{"name":"audio_only","type":"checkbox","default":false}""",
                """{"name":"download_limit","type":"slider","min":0,"max":100,"step":5,"default":0}"""
            )
        )
        assertFalse(result.issues.toString(), result.hasErrors)
        assertEquals("1080", result.defs[0].defaultValue)
        assertEquals("false", result.defs[1].defaultValue)
        assertEquals("0", result.defs[2].defaultValue)
    }

    @Test
    fun rejectsUnknownTypeAndMissingType() {
        assertTrue(errors("""{"name":"a","type":"wizard"}""").single().contains("unknown type"))
        assertTrue(errors("""{"name":"a"}""").single().contains("missing"))
    }

    @Test
    fun dropdownNeedsOptionsWithUniqueValues() {
        assertTrue(errors("""{"name":"a","type":"dropdown"}""").any { it.contains("options") })
        assertTrue(errors("""{"name":"a","type":"radio","options":["x","x"]}""").any { it.contains("unique") })
    }

    @Test
    fun multiSelectValuesMustNotContainCommas() {
        assertTrue(errors("""{"name":"a","type":"multi_select","options":["a,b","c"]}""").any { it.contains("commas") })
    }

    @Test
    fun sliderNeedsMinAndMaxInOrder() {
        assertTrue(errors("""{"name":"a","type":"slider"}""").any { it.contains("min") })
        assertTrue(errors("""{"name":"a","type":"slider","min":5,"max":5}""").any { it.contains("smaller") })
        assertTrue(errors("""{"name":"a","type":"slider","min":0,"max":5,"step":0}""").any { it.contains("step") })
    }

    @Test
    fun invalidDefaultsAreRejected() {
        assertTrue(errors("""{"name":"a","type":"number","default":"abc"}""").isNotEmpty())
        assertTrue(errors("""{"name":"a","type":"number","min":1,"max":5,"default":9}""").any { it.contains("default is invalid") })
        assertTrue(errors("""{"name":"a","type":"dropdown","options":["x"],"default":"y"}""").any { it.contains("default is invalid") })
        assertTrue(errors("""{"name":"a","type":"date_picker","default":"2026-02-30"}""").any { it.contains("default is invalid") })
        assertTrue(errors("""{"name":"a","type":"color_picker","default":"red"}""").any { it.contains("default is invalid") })
    }

    @Test
    fun invalidRegexAndFormatAreRejected() {
        assertTrue(errors("""{"name":"a","type":"text","validation":{"regex":"("}}""").any { it.contains("regular expression") })
        assertTrue(errors("""{"name":"a","type":"slider","min":0,"max":1,"format":"%q"}""").any { it.contains("format") })
    }

    @Test
    fun conditionsMustReferenceKnownVariables() {
        assertTrue(
            errors("""{"name":"a","type":"text","visible_if":{"var":"ghost"}}""").any { it.contains("unknown variable 'ghost'") }
        )
        assertTrue(errors("""{"name":"a","type":"text","visible_if":{"var":"a"}}""").any { it.contains("itself") })
    }

    @Test
    fun detectsDependencyCycles() {
        val messages = errors(
            """{"name":"a","type":"checkbox","visible_if":{"var":"b"}}""",
            """{"name":"b","type":"checkbox","visible_if":{"var":"a"}}"""
        )
        assertTrue(messages.toString(), messages.any { it.startsWith("Circular dependency") })
    }

    @Test
    fun parsesConditionShapes() {
        val result = VariableParser.parse(
            raw(
                """{"name":"mode","type":"text"}""",
                """{"name":"flag","type":"checkbox"}""",
                """{"name":"x","type":"text","visible_if":{"all":[{"var":"flag"},{"not":{"var":"mode","op":"eq","value":"a"}},{"any":[{"var":"mode","op":"in","value":["b","c"]}]}]}}"""
            )
        )
        assertFalse(result.issues.toString(), result.hasErrors)
        val condition = result.defs.last().visibleIf
        assertTrue(condition is Condition.AllOf)
        assertEquals(setOf("flag", "mode"), condition!!.references())
    }

    @Test
    fun rejectsBadConditions() {
        assertTrue(errors("""{"name":"a","type":"text","visible_if":{"var":"a","op":"zzz"}}""").any { it.contains("unknown op") })
        assertTrue(errors("""{"name":"a","type":"text","visible_if":{"all":[]}}""").isNotEmpty())
        assertTrue(errors("""{"name":"a","type":"text","visible_if":{"var":"a","all":[{"var":"a"}]}}""").any { it.contains("exactly one") })
    }

    @Test
    fun buttonNeedsActionWithKnownTargets() {
        assertTrue(errors("""{"name":"b","type":"button"}""").any { it.contains("action") })
        assertTrue(errors("""{"name":"b","type":"button","action":{"set":{"ghost":"1"}}}""").any { it.contains("unknown variable") })
        assertNotNull(
            VariableParser.parse(
                raw(
                    """{"name":"t","type":"text"}""",
                    """{"name":"b","type":"button","action":{"set":{"t":"x"}}}"""
                )
            ).defs.last().action
        )
    }

    @Test
    fun secretFlagComesFromControlOrExplicitField() {
        val defs = VariableParser.parse(
            raw(
                """{"name":"p","type":"password"}""",
                """{"name":"t","type":"text","secret":true}""",
                """{"name":"n","type":"text"}"""
            )
        ).defs
        assertEquals(listOf(true, true, false), defs.map { it.isSecret })
        assertEquals(setOf("VAR_p", "VAR_t"), FormEngine.secretEnvironmentNames(defs))
    }
}
