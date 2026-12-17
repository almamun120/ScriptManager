package app.scriptmanager.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.scriptmanager.ui.binaries.BinariesScreen
import app.scriptmanager.ui.history.HistoryScreen
import app.scriptmanager.ui.home.HomeScreen
import app.scriptmanager.ui.navigation.AppDestination
import app.scriptmanager.ui.navigation.ProfileRoutes
import app.scriptmanager.ui.navigation.TerminalRoutes
import app.scriptmanager.ui.profiles.ProfileDetailScreen
import app.scriptmanager.ui.profiles.ProfileEditorScreen
import app.scriptmanager.ui.profiles.ProfilesScreen
import app.scriptmanager.ui.settings.SettingsScreen
import app.scriptmanager.ui.terminal.TerminalScreen

@Composable
fun ScriptManagerRoot() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute != ProfileRoutes.EDIT_PATTERN && currentRoute != ProfileRoutes.DETAIL_PATTERN

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    AppDestination.entries.forEach { destination ->
                        NavigationBarItem(
                            selected = currentRoute?.substringBefore('?') == destination.route,
                            onClick = {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(destination.icon, contentDescription = null) },
                            label = {
                                Text(
                                    destination.label,
                                    maxLines = 1,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = AppDestination.Home.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(AppDestination.Home.route) { HomeScreen() }
            composable(AppDestination.Profiles.route) {
                ProfilesScreen(
                    onOpen = { id -> navController.navigate(ProfileRoutes.detail(id)) },
                    onEdit = { id -> navController.navigate(ProfileRoutes.edit(id)) }
                )
            }
            composable(
                route = ProfileRoutes.DETAIL_PATTERN,
                arguments = listOf(navArgument(ProfileRoutes.EDIT_ARG) { type = NavType.StringType })
            ) { entry ->
                val id = entry.arguments?.getString(ProfileRoutes.EDIT_ARG).orEmpty()
                ProfileDetailScreen(
                    profileId = id,
                    onEdit = { navController.navigate(ProfileRoutes.edit(id)) },
                    onBack = { navController.popBackStack() }
                )
            }
            composable(
                route = ProfileRoutes.EDIT_PATTERN,
                arguments = listOf(navArgument(ProfileRoutes.EDIT_ARG) { type = NavType.StringType })
            ) { entry ->
                ProfileEditorScreen(
                    profileId = ProfileRoutes.profileIdFrom(entry.arguments?.getString(ProfileRoutes.EDIT_ARG)),
                    onClose = { navController.popBackStack() }
                )
            }
            composable(AppDestination.Binaries.route) { BinariesScreen() }
            composable(
                route = TerminalRoutes.PATTERN,
                arguments = listOf(
                    navArgument(TerminalRoutes.HISTORY_ARG) {
                        type = NavType.LongType
                        defaultValue = -1L
                    }
                )
            ) { entry ->
                TerminalScreen(initialHistoryId = entry.arguments?.getLong(TerminalRoutes.HISTORY_ARG) ?: -1L)
            }
            composable(AppDestination.History.route) {
                HistoryScreen(onOpenLog = { id -> navController.navigate(TerminalRoutes.history(id)) })
            }
            composable(AppDestination.Settings.route) { SettingsScreen() }
        }
    }
}
