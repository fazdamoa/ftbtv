package app.ftbtv.desktop.shell

import androidx.navigation.NavHostController
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.Row
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.ui.nav.Route

/*
 * The routes the browse screens navigate to, built in one place (and unit-tested), the way the Android apps do.
 */

/** "See all" on a home row: Browse with the row's `browse` path and title. */
fun seeAllRoute(row: Row): Route.Browse {
    val show = row.id.contains("show", ignoreCase = true) || row.browse?.contains("/show") == true
    return Route.Browse(type = if (show) MediaType.Show.wire else MediaType.Movie.wire, path = row.browse, title = row.title)
}

/** Play / Resume ([startPositionMs] null = server resume position) or Start over (0). */
fun playRoute(itemId: String, startPositionMs: Long? = null): Route.Player = Route.Player(itemId, startPositionMs = startPositionMs)

/** A version picked in the Sources panel. */
fun sourceRoute(itemId: String, source: SourceInfo): Route.Player = Route.Player(itemId, sourceId = source.sourceId)

/**
 * Top-level navigation from the rail: one copy of each section above Home (Home itself pops back to the root). No
 * saveState/restoreState: Movies and Shows are the same destination with different arguments, and restoring would
 * bring back the wrong one.
 */
fun NavHostController.openSection(section: Section) {
    if (section == Section.Home) {
        if (!popBackStack(Route.Home, inclusive = false)) navigate(Route.Home)
        return
    }
    navigate(section.route) {
        popUpTo(Route.Home)
        launchSingleTop = true
    }
}

/** Back one screen; false at the root. */
fun NavHostController.back(): Boolean = previousBackStackEntry != null && popBackStack()
