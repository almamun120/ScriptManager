package app.scriptmanager

import app.scriptmanager.data.files.PackageException
import app.scriptmanager.data.files.ProfilePackage
import app.scriptmanager.data.files.ScriptStore
import app.scriptmanager.domain.model.ProfileDefinition
import app.scriptmanager.domain.model.RawVariable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProfilePackageTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun zipOf(vararg entries: Pair<String, String>): File {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private fun profileJson(content: String? = null): String {
        val inline = if (content != null) ",\"content\":\"$content\"" else ""
        return """{"schema_version":1,"profile":{"id":"p1","name":"P"},"script":{"filename":"main.sh"$inline}}"""
    }

    @Test
    fun exportThenInspectAndExtractRoundTrip() {
        val store = ScriptStore(temp.newFolder("scripts"))
        val def = ProfileDefinition(
            id = "p1", name = "P", variables = listOf(RawVariable("url", """{"name":"url","type":"text"}"""))
        )
        store.writeScript("p1", "main.sh", "echo hi")
        File(store.profileDir("p1"), "resources").mkdirs()
        File(store.profileDir("p1"), "resources/a.txt").writeText("data")

        val zip = temp.newFile("out.zip")
        zip.outputStream().use { ProfilePackage.export(def, store.listFiles("p1"), it) }

        val preview = ProfilePackage.inspect(zip)
        assertFalse(preview.allIssues.toString(), preview.hasErrors)
        assertEquals(listOf("resources/a.txt"), preview.extraFiles)

        val target = File(temp.root, "extracted")
        ProfilePackage.extract(zip, preview.definition!!, target)
        assertEquals("echo hi", File(target, "main.sh").readText())
        assertEquals("data", File(target, "resources/a.txt").readText())
    }

    @Test
    fun acceptsInlineScriptContent() {
        val zip = zipOf("profile.json" to profileJson(content = "echo inline"))
        val preview = ProfilePackage.inspect(zip)
        assertFalse(preview.hasErrors)
        val target = File(temp.root, "inline")
        ProfilePackage.extract(zip, preview.definition!!, target)
        assertEquals("echo inline", File(target, "main.sh").readText())
    }

    @Test
    fun reportsMissingScript() {
        val preview = ProfilePackage.inspect(zipOf("profile.json" to profileJson()))
        assertTrue(preview.hasErrors)
        assertTrue(preview.allIssues.any { it.field == "script" })
    }

    @Test
    fun reportsMissingProfileJson() {
        val preview = ProfilePackage.inspect(zipOf("main.sh" to "echo"))
        assertTrue(preview.hasErrors)
    }

    @Test
    fun reportsZipSlipEntries() {
        val zip = zipOf(
            "profile.json" to profileJson(content = "x"),
            "../evil.txt" to "bad"
        )
        val preview = ProfilePackage.inspect(zip)
        assertTrue(preview.hasErrors)
        assertTrue(preview.allIssues.any { it.message.contains("Unsafe") })
    }

    @Test
    fun extractRefusesUnsafeEntries() {
        val zip = zipOf(
            "profile.json" to profileJson(content = "x"),
            "scripts/../../evil.txt" to "bad"
        )
        val def = ProfilePackage.inspect(zip).definition!!
        try {
            ProfilePackage.extract(zip, def, File(temp.root, "target"))
            fail("Expected PackageException")
        } catch (expected: PackageException) {
            assertFalse(File(temp.root, "evil.txt").exists())
        }
    }

    @Test
    fun warnsAboutUnexpectedFilesAndIgnoresThem() {
        val zip = zipOf(
            "profile.json" to profileJson(content = "x"),
            "notes.txt" to "hello"
        )
        val preview = ProfilePackage.inspect(zip)
        assertFalse(preview.hasErrors)
        assertTrue(preview.allIssues.any { it.message.contains("notes.txt") })
        assertTrue(preview.extraFiles.isEmpty())
    }

    @Test
    fun rejectsNonZipFile() {
        val file = temp.newFile()
        file.writeText("this is not a zip")
        assertTrue(ProfilePackage.inspect(file).hasErrors)
    }
}
