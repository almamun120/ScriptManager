package app.scriptmanager

import app.scriptmanager.domain.binaries.BinaryManifest
import app.scriptmanager.domain.binaries.BinarySelection
import app.scriptmanager.domain.binaries.ManifestParser
import app.scriptmanager.domain.binaries.VersionComparator
import app.scriptmanager.domain.binaries.VersionOutputParser
import app.scriptmanager.domain.model.BinaryId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BinarySelectionTest {

    private val sha = "b".repeat(64)

    private fun pkg(id: String, version: String, abi: String, binary: String = "ffmpeg", extra: String = "") =
        """{"id":"$id","version":"$version","abi":"$abi","url":"https://example.org/$id-$version-$abi","sha256":"$sha","format":"zip","provides":[{"binary":"$binary","path":"bin/$binary"$extra}]}"""

    private fun manifest(vararg packages: String): BinaryManifest =
        ManifestParser.parse("""{"schema_version":1,"packages":[${packages.joinToString(",")}]}""").manifest!!

    private val sample = manifest(
        pkg("ffmpeg", "7.0", "arm64-v8a"),
        pkg("ffmpeg", "7.1", "arm64-v8a"),
        pkg("ffmpeg", "7.1", "armeabi-v7a"),
        pkg("ffmpeg", "7.1", "x86_64"),
        pkg("ffmpeg", "6.0", "armeabi-v7a")
    )

    @Test
    fun picksTheDevicesPreferredAbiPerVersionNewestFirst() {
        val candidates = BinarySelection.candidates(sample, BinaryId.FFMPEG, listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals(listOf("7.1", "7.0", "6.0"), candidates.map { it.version })
        assertEquals("arm64-v8a", candidates[0].abi)
        assertEquals("armeabi-v7a", candidates[2].abi) // 6.0 only exists for the 32-bit ABI
    }

    @Test
    fun deviceWithOnlyX86GetsTheX86Package() {
        val latest = BinarySelection.latest(sample, BinaryId.FFMPEG, listOf("x86_64"))!!
        assertEquals("x86_64", latest.abi)
        assertEquals("7.1", latest.version)
    }

    @Test
    fun unsupportedDeviceAbiHasNoPackage() {
        assertNull(BinarySelection.latest(sample, BinaryId.FFMPEG, listOf("mips")))
        assertTrue(BinarySelection.candidates(sample, BinaryId.ARIA2C, listOf("arm64-v8a")).isEmpty())
    }

    @Test
    fun anyAbiIsAFallbackAndSpecificAbiWins() {
        val m = manifest(
            pkg("ffmpeg", "1.0", "any"),
            pkg("ffmpeg", "1.0", "arm64-v8a"),
            pkg("ffmpeg", "0.9", "any")
        )
        val candidates = BinarySelection.candidates(m, BinaryId.FFMPEG, listOf("arm64-v8a"))
        assertEquals(listOf("arm64-v8a", "any"), candidates.map { it.abi })
        assertEquals("0.9", BinarySelection.forVersion(m, BinaryId.FFMPEG, "0.9", listOf("arm64-v8a"))!!.version)
        assertNull(BinarySelection.forVersion(m, BinaryId.FFMPEG, "3.0", listOf("arm64-v8a")))
    }

    @Test
    fun comparesVersions() {
        fun cmp(a: String, b: String) = VersionComparator.compare(a, b).coerceIn(-1, 1)
        assertEquals(1, cmp("7.1.1", "7.1"))
        assertEquals(-1, cmp("7.0", "7.1"))
        assertEquals(1, cmp("7.10", "7.9"))
        assertEquals(0, cmp("7.1", "7.1"))
        assertEquals(1, cmp("2025.01.02", "2024.12.06"))
        assertEquals(1, cmp("1.0", "1.0rc1"))
        assertEquals(-1, cmp("1.0rc1", "1.0"))
        assertEquals(1, cmp("1.0rc2", "1.0rc1"))
        assertEquals(1, cmp("2024.12.06.1", "2024.12.06"))
    }

    @Test
    fun parsesVersionOutput() {
        assertEquals("2025.01.15", VersionOutputParser.parse(BinaryId.YT_DLP, "2025.01.15\n"))
        assertEquals("2025.01.15.123456", VersionOutputParser.parse(BinaryId.YT_DLP, "2025.01.15.123456"))
        assertEquals("7.1", VersionOutputParser.parse(BinaryId.FFMPEG, "ffmpeg version n7.1 Copyright (c) 2000-2024"))
        assertEquals("7.1.1", VersionOutputParser.parse(BinaryId.FFMPEG, "ffmpeg version 7.1.1 Copyright"))
        assertEquals("N-117000-gabcdef", VersionOutputParser.parse(BinaryId.FFMPEG, "ffmpeg version N-117000-gabcdef Copyright"))
        assertEquals("7.1", VersionOutputParser.parse(BinaryId.FFPROBE, "ffprobe version 7.1 Copyright"))
        assertEquals("1.37.0", VersionOutputParser.parse(BinaryId.ARIA2C, "aria2 version 1.37.0\nCopyright (C) 2006"))
        assertEquals("3.12.4", VersionOutputParser.parse(BinaryId.PYTHON3, "Python 3.12.4"))
        assertNull(VersionOutputParser.parse(BinaryId.FFMPEG, "ffprobe version 7.1"))
        assertNull(VersionOutputParser.parse(BinaryId.YT_DLP, "command not found"))
        assertNull(VersionOutputParser.parse(BinaryId.PYTHON3, ""))
    }
}
