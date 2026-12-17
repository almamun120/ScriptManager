package app.scriptmanager.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector

enum class AppDestination(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Home", Icons.Filled.Home),
    Profiles("profiles", "Profiles", Icons.AutoMirrored.Filled.List),
    Binaries("binaries", "Binaries", Icons.Filled.Build),
    Terminal("terminal", "Terminal", Icons.Filled.PlayArrow),
    History("history", "History", Icons.Filled.DateRange),
    Settings("settings", "Settings", Icons.Filled.Settings)
}

object ProfileRoutes {
    const val EDIT_ARG = "profileId"
    const val EDIT_PATTERN = "profile_edit/{profileId}"
    const val DETAIL_PATTERN = "profile_detail/{profileId}"
    private const val NEW = "new"

    fun detail(profileId: String): String = "profile_detail/$profileId"

    fun edit(profileId: String?): String = "profile_edit/" + (profileId ?: NEW)

    /** Returns null for a new profile. */
    fun profileIdFrom(argument: String?): String? = argument?.takeIf { it != NEW }
}

object TerminalRoutes {
    const val HISTORY_ARG = "historyId"
    const val PATTERN = "terminal?historyId={historyId}"

    /** Opens the Terminal with the saved log of a finished run. */
    fun history(historyId: Long): String = "terminal?historyId=$historyId"
}
