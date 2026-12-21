package app.scriptmanager

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ScriptManagerApp : Application() {

    lateinit var container: AppContainer
        private set

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        app.scriptmanager.data.execution.TermuxProcess.appContext = applicationContext
        container = AppContainer(this)
        applicationScope.launch {
            container.appPaths.ensureLayout()
            container.updateScheduler.apply(container.settingsRepository.settings.first().autoUpdateCheck)
            container.binaryManager.initialize()
            container.scriptEngine.initialize()
        }
    }
}
