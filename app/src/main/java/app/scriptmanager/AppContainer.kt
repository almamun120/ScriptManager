package app.scriptmanager

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.scriptmanager.core.storage.AppPaths
import app.scriptmanager.core.storage.WorkingDirectoryResolver
import app.scriptmanager.data.binaries.BinaryManager
import app.scriptmanager.data.binaries.BinaryTester
import app.scriptmanager.data.binaries.Downloader
import app.scriptmanager.data.binaries.ManifestClient
import app.scriptmanager.data.binaries.UpdateScheduler
import app.scriptmanager.data.db.AppDatabase
import app.scriptmanager.data.files.ScriptStore
import app.scriptmanager.data.repository.BinaryRepository
import app.scriptmanager.data.repository.HistoryRepository
import app.scriptmanager.data.repository.ProfileRepository
import app.scriptmanager.data.repository.SettingsRepository
import app.scriptmanager.ui.ViewModelFactory
import app.scriptmanager.ui.profiles.ProfileEditorViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency container: keeps the app lightweight, no DI framework needed yet. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val appPaths: AppPaths = AppPaths(appContext)
    val database: AppDatabase by lazy { AppDatabase.create(appContext) }

    val scriptStore: ScriptStore by lazy { ScriptStore(appPaths.scriptsDir) }
    val workingDirResolver: WorkingDirectoryResolver by lazy { WorkingDirectoryResolver(appContext, appPaths) }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(database.settingsDao()) }
    val profileRepository: ProfileRepository by lazy {
        ProfileRepository(database.profileDao(), database.historyDao(), scriptStore, appPaths.tmpDir)
    }
    val binaryRepository: BinaryRepository by lazy { BinaryRepository(database.binaryDao()) }
    val historyRepository: HistoryRepository by lazy { HistoryRepository(database.historyDao()) }

    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val binaryManager: BinaryManager by lazy {
        BinaryManager(
            paths = appPaths,
            dao = database.binaryDao(),
            settings = settingsRepository,
            manifestClient = ManifestClient(),
            downloader = Downloader(),
            tester = BinaryTester(),
            deviceAbis = Build.SUPPORTED_ABIS.toList(),
            defaultManifestUrl = BuildConfig.DEFAULT_MANIFEST_URL,
            scope = managerScope
        )
    }
    val updateScheduler: UpdateScheduler by lazy { UpdateScheduler(appContext) }

    val viewModelFactory: ViewModelFactory by lazy { ViewModelFactory(this) }

    /** The editor needs the profile ID (null = new profile), so it gets its own factory. */
    fun profileEditorFactory(profileId: String?): ViewModelProvider.Factory =
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ProfileEditorViewModel(profileId, profileRepository, settingsRepository, workingDirResolver) as T
        }
}
