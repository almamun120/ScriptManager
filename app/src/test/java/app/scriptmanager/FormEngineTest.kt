package app.scriptmanager

import app.scriptmanager.domain.model.RawVariable
import app.scriptmanager.domain.variables.FormEngine
import app.scriptmanager.domain.variables.Numbers
import app.scriptmanager.domain.variables.VariableDef
import app.scriptmanager.domain.variables.VariableParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormEngineTest {

    private fun defs(vararg json: String): List<VariableDef> {
        val result = VariableParser.parse(json.map { RawVariable(JSONObject(it).getString("name"), it) })
        assertFalse(result.issues.toString(), result.hasErrors)
        return result.defs
    }

    private val downloader = defs(
        """{"name":"mode","type":"dropdown","default":"video","options":["video","audio","playlist"]}""",
        """{"name":"audio_only","type":"checkbox","default":false}""",
        """{"name":"quality","type":"radio","default":"1080","options":["1080","720"],"visible_if":{"var":"audio_only","op":"eq","value":false}}""",
        """{"name":"playlist_items","type":"text","required":true,"visible_if":{"var":"mode","op":"eq","value":"playlist"}}""",
        """{"name":"quality_note","type":"text","visible_if":{"var":"quality","op":"eq","value":"720"}}""",
        """{"name":"url","type":"text","required":true,"enabled_if":{"var":"mode","op":"ne","value":"audio"}}"""
    )

    @Test
    fun initialValuesUseDefaultsAndStoredValues() {
        val values = FormEngine.initialValues(downloader, mapOf("mode" to "audio", "ghost" to "x"))
        assertEquals("audio", values["mode"])
        assertEquals("false", values["audio_only"])
        assertEquals("1080", values["quality"])
        assertFalse(values.containsKey("ghost"))
    }

    @Test
    fun checkboxHidesVideoQuality() {
        val values = FormEngine.initialValues(downloader, emptyMap())
        assertTrue(FormEngine.evaluate(downloader, values)["quality"]!!.visible)
        val audioOnly = values + ("audio_only" to "true")
        assertFalse(FormEngine.evaluate(downloader, audioOnly)["quality"]!!.visible)
    }

    @Test
    fun playlistModeShowsPlaylistSettings() {
        val values = FormEngine.initialValues(downloader, emptyMap())
        assertFalse(FormEngine.evaluate(downloader, values)["playlist_items"]!!.visible)
        assertTrue(FormEngine.evaluate(downloader, values + ("mode" to "playlist"))["playlist_items"]!!.visible)
    }

    @Test
    fun hiddenParentHidesDependentsToo() {
        // quality_note depends on quality == 720; when quality is hidden its effective value is empty.
        val values = FormEngine.initialValues(downloader, emptyMap()) + ("quality" to "720")
        assertTrue(FormEngine.evaluate(downloader, values)["quality_note"]!!.visible)
        val hidden = values + ("audio_only" to "true")
        assertFalse(FormEngine.evaluate(downloader, hidden)["quality_note"]!!.visible)
    }

    @Test
    fun conditionalEnablement() {
        val values = FormEngine.initialValues(downloader, emptyMap())
        assertTrue(FormEngine.evaluate(downloader, values)["url"]!!.enabled)
        val state = FormEngine.evaluate(downloader, values + ("mode" to "audio"))["url"]!!
        assertTrue(state.visible)
        assertFalse(state.enabled)
    }

    @Test
    fun requiredVariablesAreValidatedOnlyWhenVisible() {
        val values = FormEngine.initialValues(downloader, emptyMap())
        // url is visible and required; playlist_items is hidden.
        assertEquals(listOf("url"), FormEngine.validateForRun(downloader, values).map { it.name })
        val playlist = values + ("mode" to "playlist") + ("url" to "https://x")
        assertEquals(listOf("playlist_items"), FormEngine.validateForRun(downloader, playlist).map { it.name })
        val ok = playlist + ("playlist_items" to "1-3")
        assertTrue(FormEngine.validateForRun(downloader, ok).isEmpty())
    }

    @Test
    fun environmentContainsOnlyVisibleValues() {
        val values = FormEngine.initialValues(downloader, emptyMap()) + ("url" to "https://x")
        val env = FormEngine.toEnvironment(downloader, values)
        assertEquals("https://x", env["VAR_url"])
        assertEquals("false", env["VAR_audio_only"])
        assertEquals("1080", env["VAR_quality"])
        assertFalse(env.containsKey("VAR_playlist_items"))
    }

    @Test
    fun validatesNumbersRangesAndText() {
        val d = defs(
            """{"name":"n","type":"number","min":1,"max":5}""",
            """{"name":"d","type":"decimal","min":0,"max":1}""",
            """{"name":"t","type":"text","validation":{"regex":"[a-z]+","regex_message":"letters only","min_length":2,"max_length":4}}""",
            """{"name":"r","type":"range_slider","min":0,"max":10}"""
        )
        val byName = d.associateBy { it.name }
        assertNull(FormEngine.validateValue(byName["n"]!!, "3"))
        assertNotNull(FormEngine.validateValue(byName["n"]!!, "3.5"))
        assertNotNull(FormEngine.validateValue(byName["n"]!!, "9"))
        assertNull(FormEngine.validateValue(byName["d"]!!, "0.5"))
        assertNotNull(FormEngine.validateValue(byName["d"]!!, "1.5"))
        assertEquals("letters only", FormEngine.validateValue(byName["t"]!!, "ab1"))
        assertNotNull(FormEngine.validateValue(byName["t"]!!, "a"))
        assertNotNull(FormEngine.validateValue(byName["t"]!!, "abcde"))
        assertNull(FormEngine.validateValue(byName["t"]!!, "abc"))
        assertNull(FormEngine.validateValue(byName["r"]!!, "2,8"))
        assertNotNull(FormEngine.validateValue(byName["r"]!!, "8,2"))
        assertNotNull(FormEngine.validateValue(byName["r"]!!, "2,20"))
    }

    @Test
    fun requiredBooleanMustBeEnabled() {
        val d = defs("""{"name":"accept","type":"checkbox","required":true}""").single()
        assertNotNull(FormEngine.validateValue(d, "false"))
        assertNull(FormEngine.validateValue(d, "true"))
    }

    @Test
    fun multiSelectAndOptionsAreChecked() {
        val d = defs(
            """{"name":"f","type":"multi_select","options":["a","b","c"]}""",
            """{"name":"s","type":"segmented","options":["x","y"]}"""
        ).associateBy { it.name }
        assertNull(FormEngine.validateValue(d["f"]!!, "a,c"))
        assertNotNull(FormEngine.validateValue(d["f"]!!, "a,z"))
        assertNull(FormEngine.validateValue(d["s"]!!, "x"))
        assertNotNull(FormEngine.validateValue(d["s"]!!, "q"))
    }

    @Test
    fun rangeSliderExportsMinAndMax() {
        val d = defs("""{"name":"hours","type":"range_slider","min":0,"max":24,"default":[8,20]}""")
        val env = FormEngine.toEnvironment(d, FormEngine.initialValues(d, emptyMap()))
        assertEquals("8,20", env["VAR_hours"])
        assertEquals("8", env["VAR_hours_min"])
        assertEquals("20", env["VAR_hours_max"])
    }

    @Test
    fun secretsAreNeverRestoredAndAreListedForMasking() {
        val d = defs(
            """{"name":"key","type":"secret"}""",
            """{"name":"user","type":"text"}"""
        )
        val values = FormEngine.initialValues(d, mapOf("key" to "stored-secret", "user" to "bob"))
        assertEquals("", values["key"])
        assertEquals("bob", values["user"])
        assertEquals(listOf("s3cret"), FormEngine.secretValues(d, values + ("key" to "s3cret")))
    }

    @Test
    fun buttonSetsValuesAndCanReset() {
        val d = defs(
            """{"name":"mode","type":"dropdown","default":"video","options":["video","audio"]}""",
            """{"name":"note","type":"text","default":"hello"}""",
            """{"name":"go_audio","type":"button","action":{"set":{"mode":"audio"}}}""",
            """{"name":"wipe","type":"button","action":{"reset":true,"set":{"note":"fresh"}}}"""
        )
        val start = FormEngine.initialValues(d, emptyMap()) + ("note" to "edited")
        val afterSet = FormEngine.applyButton(d, start, d[2].action!!)
        assertEquals("audio", afterSet["mode"])
        assertEquals("edited", afterSet["note"])
        val afterReset = FormEngine.applyButton(d, afterSet, d[3].action!!)
        assertEquals("video", afterReset["mode"])
        assertEquals("fresh", afterReset["note"])
    }

    @Test
    fun layoutSortsByOrderAndGroupsInFirstAppearanceOrder() {
        val d = defs(
            """{"name":"c","type":"text","group":"B","order":3}""",
            """{"name":"a","type":"text","group":"A","order":1}""",
            """{"name":"b","type":"text","group":"B","order":2}""",
            """{"name":"z","type":"text"}"""
        )
        val sections = FormEngine.layout(d)
        // "z" has no group and its default order equals its index (3), so its section comes last.
        assertEquals(listOf("A", "B", null), sections.map { it.title })
        assertEquals(listOf("b", "c"), sections[1].variables.map { it.name })
    }

    @Test
    fun canonicalNumbersHideFloatingPointNoise() {
        assertEquals("5", Numbers.canonical(5.0))
        assertEquals("1.5", Numbers.canonical(1.5))
        assertEquals("0.3", Numbers.canonical(0.1 + 0.2))
        assertEquals("-2", Numbers.canonical(-2.0))
    }
}
