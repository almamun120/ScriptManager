package app.scriptmanager

import app.scriptmanager.domain.binaries.ManifestParser
import app.scriptmanager.domain.binaries.PackageFormat
import app.scriptmanager.domain.model.BinaryId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestParserTest {

    private val sha = "a".repeat(64)

    private fun ffmpegPackage(
        version: String = "7.1.1",
        abi: String = "arm64-v8a",
        url: String = "https://example.org/ffmpeg-$version-$abi.zip",
        hash: String = sha,
        provides: String = """[{"binary":"ffmpeg","path":"bin/ffmpeg"},{"binary":"ffprobe","path":"bin/ffprobe"}]"""
    ) = """{"id":"ffmpeg","version":"$version","abi":"$abi","url":"$url","sha256":"$hash","size":1000,"format":"zip","provides":$provides}"""

    private fun manifest(vararg packages: String) = """{"schema_version":1,"packages":[${packages.joinToString(",")}]}"""

    @Test
    fun parsesValidManifest() {
        val result = ManifestParser.parse(manifest(ffmpegPackage()))
        assertFalse(result.hasErrors)
        val pkg = result.manifest!!.packages.single()
        assertEquals("ffmpeg", pkg.id)
        assertEquals(PackageFormat.ZIP, pkg.format)
        assertEquals(listOf(BinaryId.FFMPEG, BinaryId.FFPROBE), pkg.provides.map { it.binary })
        assertEquals(1000L, pkg.size)
    }

    @Test
    fun normalizesChecksumToLowerCase() {
        val result = ManifestParser.parse(manifest(ffmpegPackage(hash = "AB".repeat(32))))
        assertEquals("ab".repeat(32), result.manifest!!.packages.single().sha256)
    }

    @Test
    fun rejectsInvalidJsonAndSchemaVersions() {
        assertTrue(ManifestParser.parse("nope").hasErrors)
        assertTrue(ManifestParser.parse("""{"packages":[]}""").hasErrors)
        assertTrue(ManifestParser.parse("""{"schema_version":2,"packages":[]}""").hasErrors)
        assertTrue(ManifestParser.parse("""{"schema_version":1}""").hasErrors)
    }

    @Test
    fun skipsInvalidPackagesButKeepsValidOnes() {
        val result = ManifestParser.parse(
            manifest(
                ffmpegPackage(),
                ffmpegPackage(version = "7.0", url = "http://example.org/insecure.zip"),
                ffmpegPackage(version = "6.9", hash = "xyz"),
                ffmpegPackage(version = "6.8", abi = "mips"),
                ffmpegPackage(version = "6.7", provides = """[{"binary":"ffmpeg","path":"../evil"}]""")
            )
        )
        assertFalse(result.hasErrors)
        assertEquals(listOf("7.1.1"), result.manifest!!.packages.map { it.version })
        assertEquals(4, result.issues.size)
    }

    @Test
    fun ignoresUnknownBinariesWithAWarning() {
        val result = ManifestParser.parse(
            manifest(ffmpegPackage(provides = """[{"binary":"wget","path":"bin/wget"},{"binary":"ffmpeg","path":"bin/ffmpeg"}]"""))
        )
        assertEquals(listOf(BinaryId.FFMPEG), result.manifest!!.packages.single().provides.map { it.binary })
        assertEquals(1, result.issues.size)
    }

    @Test
    fun runnerMustMatchWhatTheBinaryRequires() {
        val ytDlp = """{"id":"yt-dlp","version":"2025.01.15","abi":"any","url":"https://example.org/yt-dlp","sha256":"$sha","format":"raw","provides":[{"binary":"yt-dlp","path":"yt-dlp","runner":"python3"}]}"""
        assertEquals(1, ManifestParser.parse(manifest(ytDlp)).manifest!!.packages.size)
        val noRunner = ytDlp.replace(""","runner":"python3"""", "")
        assertTrue(ManifestParser.parse(manifest(noRunner)).manifest!!.packages.isEmpty())
        val ffmpegWithRunner = ffmpegPackage(provides = """[{"binary":"ffmpeg","path":"bin/ffmpeg","runner":"python3"}]""")
        assertTrue(ManifestParser.parse(manifest(ffmpegWithRunner)).manifest!!.packages.isEmpty())
    }

    @Test
    fun rawPackagesProvideExactlyOneFlatFile() {
        val raw = """{"id":"tool","version":"1.0","abi":"any","url":"https://example.org/t","sha256":"$sha","format":"raw","provides":[%s]}"""
        val two = raw.format("""{"binary":"aria2c","path":"aria2c"},{"binary":"python3","path":"python3"}""")
        val nested = raw.format("""{"binary":"aria2c","path":"bin/aria2c"}""")
        val ok = raw.format("""{"binary":"aria2c","path":"aria2c"}""")
        assertTrue(ManifestParser.parse(manifest(two)).manifest!!.packages.isEmpty())
        assertTrue(ManifestParser.parse(manifest(nested)).manifest!!.packages.isEmpty())
        assertNotNull(ManifestParser.parse(manifest(ok)).manifest!!.packages.singleOrNull())
    }
}
