package app.scriptmanager

import app.scriptmanager.data.profile.ProfileJson
import app.scriptmanager.domain.model.IssueSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileJsonTest {

    private val valid = """
        {"schema_version":1,
         "profile":{"id":"youtube_downloader","name":"YouTube Downloader","description":"d","script_type":"shell"},
         "working_directory":"downloads",
         "script":{"filename":"main.sh","content":"echo hi"},
         "env":{"A":"1"},"args":["--x"],
         "variables":[{"name":"url","type":"text","required":true},{"name":"quality","type":"dropdown","options":["best","720"]}]}
    """.trimIndent()

    @Test
    fun parsesValidProfile() {
        val result = ProfileJson.parse(valid)
        assertFalse(result.hasErrors)
        val def = result.definition!!
        assertEquals("youtube_downloader", def.id)
        assertEquals("YouTube Downloader", def.name)
        assertEquals("downloads", def.workingDir.subPath)
        assertEquals("echo hi", def.scriptContent)
        assertEquals(mapOf("A" to "1"), def.env)
        assertEquals(listOf("--x"), def.args)
        assertEquals(listOf("url", "quality"), def.variables.map { it.name })
    }

    @Test
    fun rejectsFutureSchemaVersion() {
        val result = ProfileJson.parse(valid.replace("\"schema_version\":1", "\"schema_version\":2"))
        assertTrue(result.hasErrors)
        assertNull(result.definition)
    }

    @Test
    fun rejectsMissingSchemaVersion() {
        val result = ProfileJson.parse(valid.replace("\"schema_version\":1,", ""))
        assertTrue(result.hasErrors)
        assertNull(result.definition)
    }

    @Test
    fun rejectsInvalidJson() {
        assertTrue(ProfileJson.parse("not json").hasErrors)
    }

    @Test
    fun rejectsInvalidId() {
        val result = ProfileJson.parse(valid.replace("youtube_downloader", "Bad Id"))
        assertTrue(result.issues.any { it.field == "id" && it.severity == IssueSeverity.ERROR })
    }

    @Test
    fun rejectsDuplicateVariableNames() {
        val result = ProfileJson.parse(valid.replace("\"name\":\"quality\"", "\"name\":\"url\""))
        assertTrue(result.issues.any { it.field == "variables" && it.message.contains("Duplicate") })
    }

    @Test
    fun rejectsPathTraversalInWorkingDirectory() {
        val result = ProfileJson.parse(valid.replace("\"downloads\"", "\"../outside\""))
        assertTrue(result.issues.any { it.field == "working_directory" && it.severity == IssueSeverity.ERROR })
    }

    @Test
    fun nonPortableWorkingDirectoryModeIsOnlyAWarning() {
        val json = valid.replace(
            "\"working_directory\":\"downloads\"",
            "\"working_directory\":{\"mode\":\"SAF\",\"path\":\"x\"}"
        )
        val result = ProfileJson.parse(json)
        assertFalse(result.hasErrors)
        assertTrue(result.issues.any { it.field == "working_directory" && it.severity == IssueSeverity.WARNING })
    }

    @Test
    fun exportedJsonCanBeParsedAgain() {
        val original = ProfileJson.parse(valid).definition!!
        val again = ProfileJson.parse(ProfileJson.toJson(original))
        assertFalse(again.hasErrors)
        val def = again.definition!!
        assertEquals(original.id, def.id)
        assertEquals(original.name, def.name)
        assertEquals(original.env, def.env)
        assertEquals(original.args, def.args)
        assertEquals(original.workingDir.subPath, def.workingDir.subPath)
        assertEquals(original.variables.map { it.name }, def.variables.map { it.name })
        assertEquals("", def.scriptContent)
    }
}
