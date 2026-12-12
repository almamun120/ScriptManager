package app.scriptmanager.data.repository

import app.scriptmanager.data.db.AppSettingEntity
import app.scriptmanager.data.db.SettingsDao
import app.scriptmanager.domain.model.AppSettings
import app.scriptmanager.domain.model.SettingKeys
import app.scriptmanager.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SettingsRepository(private val dao: SettingsDao) {

    val settings: Flow<AppSettings> = dao.observeAll().map { rows ->
        AppSettings.fromMap(rows.associate { it.settingKey to it.settingValue })
    }

    suspend fun setThemeMode(mode: ThemeMode) = put(SettingKeys.THEME_MODE, mode.name)

    suspend fun setDynamicColor(enabled: Boolean) = put(SettingKeys.DYNAMIC_COLOR, enabled.toString())

    suspend fun setAutoUpdateCheck(enabled: Boolean) = put(SettingKeys.AUTO_UPDATE_CHECK, enabled.toString())

    suspend fun setLogTimestamps(enabled: Boolean) = put(SettingKeys.LOG_TIMESTAMPS, enabled.toString())

    suspend fun setBinaryManifestUrl(url: String) = put(SettingKeys.BINARY_MANIFEST_URL, url)

    /** Pass null to reset to the app-private default. */
    suspend fun setDefaultWorkingDirUri(uri: String?) {
        if (uri == null) dao.delete(SettingKeys.DEFAULT_WORKING_DIR_URI)
        else put(SettingKeys.DEFAULT_WORKING_DIR_URI, uri)
    }

    private suspend fun put(key: String, value: String) = dao.upsert(AppSettingEntity(key, value))
}
