package app.ftbtv.desktop.settings

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.ftbtv.core.model.User
import androidx.compose.runtime.rememberCoroutineScope
import app.ftbtv.core.ui.di.LocalAppContainer
import kotlinx.coroutines.launch
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.desktop.window.AppShortcuts

/**
 * Settings destinations. Called from shell/Shell.kt.
 * Also binds the NavHost for the app-wide Ctrl+F → Search shortcut (see [AppShortcuts]).
 */
fun NavGraphBuilder.settingsGraph(@Suppress("UNUSED_PARAMETER") user: User, nav: NavHostController) {
    AppShortcuts.bindNavigation(nav)
    composable<Route.Settings> {
        SettingsScreen(
            onSubtitleAppearance = { nav.navigate(Route.SubtitleAppearance) },
            onApproveDevice = { nav.navigate(Route.ApproveDevice()) },
        )
    }
    composable<Route.SubtitleAppearance> {
        // Just the settings store (SettingsViewModel would also load sessions and check for updates).
        val store = LocalAppContainer.current.data.settingsStore
        val settings by store.settings.collectAsStateWithLifecycle()
        val scope = rememberCoroutineScope()
        SubtitleAppearanceContent(
            settings.subtitleStyle,
            onChange = { style -> scope.launch { store.update { it.copy(subtitleStyle = style) } } },
            onBack = { nav.popBackStack() },
        )
    }
    composable<Route.ApproveDevice> { e ->
        ApproveDeviceScreen(e.toRoute<Route.ApproveDevice>().userCode, onBack = { nav.popBackStack() })
    }
}
