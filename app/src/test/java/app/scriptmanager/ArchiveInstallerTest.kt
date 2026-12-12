package app.scriptmanager

import app.scriptmanager.data.binaries.ArchiveInstaller
import app.scriptmanager.data.binaries.InstallException
import app.scriptmanager.domain.binaries.ManifestBinary
import app.scriptmanager.domain.binaries.ManifestPackage
import app.scriptmanager.domain.binaries.PackageFormat
import app.scriptmanager.domain.model.BinaryId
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

class ArchiveInstallerTest {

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

    private fun ffmpegPackage(format: PackageFormat = PackageFormat.ZIP, provides: List<ManifestBinary> = listOf(
        ManifestBinary(BinaryId.FFMPEG, "bin/ffmpeg", null),
        ManifestBinary(BinaryId.FFPROBE, "bin/ffprobe", null)
    ), executables: List<String> = emptyList()) = ManifestPackage(
        "ffmpeg", "7.1", "arm64-v8a", "https://example.org/x", "0".repeat(64), null, format, provides, executables
    )

    @Test
    fun unpacksZipAndMarksProvidedFilesExecutable() {
        val zip = zipOf("bin/ffmpeg" to "a", "bin/ffprobe" to "b", "lib/libx.so" to "c")
        val target = File(temp.root, "out")
        ArchiveInstaller.install(ffmpegPackage(), zip, target)
        assertEquals("a", File(target, "bin/ffmpeg").readText())
        assertEquals("c", File(target, "lib/libx.so").readText())
        assertTrue(File(target, "bin/ffmpeg").canExecute())
        assertTrue(File(target, "bin/ffprobe").canExecute())
    }

    @Test
    fun marksExtraExecutables() {
        val zip = zipOf("bin/ffmpeg" to "a", "bin/ffprobe" to "b", "libexec/helper" to "h")
        val target = File(temp.root, "out")
        ArchiveInstaller.install(ffmpegPackage(executables = listOf("libexec/helper")), zip, target)
        assertTrue(File(target, "libexec/helper").canExecute())
    }

    @Test
    fun failsWhenAPromisedFileIsMissing() {
        val zip = zipOf("bin/ffmpeg" to "a")
        try {
            ArchiveInstaller.install(ffmpegPackage(), zip, File(temp.root, "out"))
            fail("Expected InstallException")
        } catch (e: InstallException) {
            assertTrue(e.message!!.contains("bin/ffprobe"))
        }
    }

    @Test
    fun rejectsPathTraversalEntries() {
        val zip = zipOf("bin/ffmpeg" to "a", "bin/ffprobe" to "b", "../evil.txt" to "bad")
        try {
            ArchiveInstaller.install(ffmpegPackage(), zip, File(temp.root, "out"))
            fail("Expected InstallException")
        } catch (e: InstallException) {
            assertFalse(File(temp.root, "evil.txt").exists())
        }
    }

    @Test
    fun installsRawFilesUnderTheirFlatName() {
        val raw = temp.newFile()
        raw.writeText("#!/usr/bin/env python3\nprint('hi')\n")
        val pkg = ffmpegPackage(PackageFormat.RAW, listOf(ManifestBinary(BinaryId.YT_DLP, "yt-dlp", BinaryId.PYTHON3)))
        val target = File(temp.root, "raw-out")
        ArchiveInstaller.install(pkg, raw, target)
        assertEquals(raw.readText(), File(target, "yt-dlp").readText())
        assertTrue(File(target, "yt-dlp").canExecute())
    }
}
