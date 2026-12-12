package app.scriptmanager.domain.model

enum class ThemeMode { SYSTEM, LIGHT, DARK }

object SettingKeys {
    const val THEME_MODE = "theme_mode"
    const val DYNAMIC_COLOR = "dynamic_color"
    const val AUTO_UPDATE_CHECK = "auto_update_check"
    const val DEFAULT_WORKING_DIR_URI = "default_working_dir_uri"
    const val BINARY_MANIFEST_URL = "binary_manifest_url"
    const val LOG_TIMESTAMPS = "log_timestamps"
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val autoUpdateCheck: Boolean = false,
    val defaultWorkingDirUri: String? = null,
    val binaryManifestUrl: String = "",
    val logTimestamps: Boolean = true
) {
    companion object {
        fun fromMap(values: Map<String, String>): AppSettings = AppSettings(
            themeMode = values[SettingKeys.THEME_MODE]
                ?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
                ?: ThemeMode.SYSTEM,
            dynamicColor = values[SettingKeys.DYNAMIC_COLOR]?.toBooleanStrictOrNull() ?: true,
            autoUpdateCheck = values[SettingKeys.AUTO_UPDATE_CHECK]?.toBooleanStrictOrNull() ?: false,
            defaultWorkingDirUri = values[SettingKeys.DEFAULT_WORKING_DIR_URI]?.takeIf { it.isNotBlank() },
            binaryManifestUrl = values[SettingKeys.BINARY_MANIFEST_URL].orEmpty(),
            logTimestamps = values[SettingKeys.LOG_TIMESTAMPS]?.toBooleanStrictOrNull() ?: true
        )
    }
}
