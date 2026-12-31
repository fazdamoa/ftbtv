package app.ftbtv.desktop.player

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.ftbtv.core.ui.nav.Route

/** Player destinations. Called from shell/Shell.kt. */
fun NavGraphBuilder.playerGraph(nav: NavHostController) {
    composable<Route.Player> { entry ->
        val route = entry.toRoute<Route.Player>()
        // Only pop if this entry is still on top (the window close button and Esc can both fire).
        fun leave(): Boolean = nav.currentBackStackEntry?.id == entry.id && nav.popBackStack()
        PlayerRoute(
            route = route,
            onExit = { leave() },
            onRestart = { if (leave()) nav.navigate(route) },
        )
    }
}
