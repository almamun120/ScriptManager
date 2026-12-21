package app.scriptmanager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.scriptmanager.ui.AppViewModel
import app.scriptmanager.ui.ScriptManagerRoot
import app.scriptmanager.ui.appViewModel
import app.scriptmanager.ui.theme.ScriptManagerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf("com.termux.permission.RUN_COMMAND"), 1)
        enableEdgeToEdge()
        setContent {
            val viewModel: AppViewModel = appViewModel()
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            ScriptManagerTheme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor
            ) {
                ScriptManagerRoot()
            }
        }
    }
}
