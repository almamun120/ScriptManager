package app.scriptmanager.ui.terminal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.scriptmanager.ui.components.EmptyState
import app.scriptmanager.ui.components.ScreenTitle

@Composable
fun TerminalScreen() {
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Terminal")
        EmptyState(
            title = "No sessions",
            message = "Live output for running profiles appears here once the execution engine and terminal are implemented (Phase 6 and Phase 7)."
        )
    }
}
