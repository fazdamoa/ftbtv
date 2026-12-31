package app.ftbtv.desktop.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.desktop.components.FtIcons

/** The nav rail's top-level sections and the route each one opens. [bottom] ones sit at the foot of the rail. */
enum class Section(val label: String, val icon: ImageVector, val route: Route, val bottom: Boolean = false) {
    Home("Home", Icons.Filled.Home, Route.Home),
    Search("Search", Icons.Filled.Search, Route.Search),
    Movies("Movies", FtIcons.Movie, Route.Browse(type = "movie")),
    Shows("Shows", FtIcons.Tv, Route.Browse(type = "show")),
    MyList("My list", FtIcons.Library, Route.MyList),
    Requests("Requests", FtIcons.Download, Route.Requests),
    Settings("Settings", Icons.Filled.Settings, Route.Settings, bottom = true),
    ;

    companion object {
        /** The section a back-stack entry belongs to (null for pushed screens such as Detail, Player or See all). */
        fun of(entry: NavBackStackEntry?): Section? {
            val d = entry?.destination ?: return null
            return when {
                d.hasRoute<Route.Home>() -> Home
                d.hasRoute<Route.Browse>() -> {
                    val r = entry.toRoute<Route.Browse>()
                    when {
                        r.path != null -> null // "See all" from a home row
                        r.type == "show" -> Shows
                        else -> Movies
                    }
                }
                d.hasRoute<Route.Search>() -> Search
                d.hasRoute<Route.MyList>() -> MyList
                d.hasRoute<Route.Requests>() -> Requests
                d.hasRoute<Route.Settings>() || d.hasRoute<Route.SubtitleAppearance>() || d.hasRoute<Route.ApproveDevice>() -> Settings
                else -> null
            }
        }
    }
}
