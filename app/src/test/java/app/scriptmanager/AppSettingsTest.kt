package app.scriptmanager

import app.scriptmanager.core.util.TimeFormat
import app.scriptmanager.domain.model.AppSettings
import app.scriptmanager.domain.model.ExecutionState
import app.scriptmanager.domain.model.SettingKeys
import app.scriptmanager.domain.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {

    @Test
    fun emptyMapGivesDefaults() {
        val settings = AppSettings.fromMap(emptyMap())
        assertEquals(ThemeMode.SYSTEM, settings.themeMode)
        assertTrue(settings.dynamicColor)
        assertFalse(settings.autoUpdateCheck)
        assertNull(settings.defaultWorkingDirUri)
        assertEquals("", settings.binaryManifestUrl)
        assertTrue(settings.logTimestamps)
    }

    @Test
    fun storedValuesAreParsed() {
        val settings = AppSettings.fromMap(
            mapOf(
                SettingKeys.THEME_MODE to "DARK",
                SettingKeys.DYNAMIC_COLOR to "false",
                SettingKeys.AUTO_UPDATE_CHECK to "true",
                SettingKeys.DEFAULT_WORKING_DIR_URI to "content://tree/abc",
                SettingKeys.BINARY_MANIFEST_URL to "https://example.org/manifest.json",
                SettingKeys.LOG_TIMESTAMPS to "false"
            )
        )
        assertEquals(ThemeMode.DARK, settings.themeMode)
        assertFalse(settings.dynamicColor)
        assertTrue(settings.autoUpdateCheck)
        assertEquals("content://tree/abc", settings.defaultWorkingDirUri)
        assertEquals("https://example.org/manifest.json", settings.binaryManifestUrl)
        assertFalse(settings.logTimestamps)
    }

    @Test
    fun invalidValuesFallBackToDefaults() {
        val settings = AppSettings.fromMap(
            mapOf(
                SettingKeys.THEME_MODE to "PURPLE",
                SettingKeys.DYNAMIC_COLOR to "maybe",
                SettingKeys.DEFAULT_WORKING_DIR_URI to "   "
            )
        )
        assertEquals(ThemeMode.SYSTEM, settings.themeMode)
        assertTrue(settings.dynamicColor)
        assertNull(settings.defaultWorkingDirUri)
    }

    @Test
    fun executionStateActiveFlag() {
        assertTrue(ExecutionState.RUNNING.isActive)
        assertTrue(ExecutionState.PAUSED.isActive)
        assertFalse(ExecutionState.STOPPED.isActive)
        assertFalse(ExecutionState.COMPLETED.isActive)
    }

    @Test
    fun durationFormatting() {
        assertEquals("6s", TimeFormat.duration(6_000))
        assertEquals("4m 05s", TimeFormat.duration(245_000))
        assertEquals("1h 02m 03s", TimeFormat.duration(3_723_000))
        assertEquals("0s", TimeFormat.duration(-5))
    }
}
