package app.ftbtv.core.ui.nav

import kotlinx.serialization.Serializable

/**
 * Navigation destinations shared by the TV and phone UIs (navigation-compose type-safe routes):
 * `navController.navigate(Route.Detail("m603"))`, `composable<Route.Detail> { val r = it.toRoute<Route.Detail>() }`.
 * Each UI decides how to present them (e.g. Sources is a bottom sheet on phone, a side panel on TV).
 */
sealed interface Route {
    @Serializable data object Login : Route
    @Serializable data object Home : Route

    /** [type] "movie" | "show"; or [path] from a home row's `browse` ("see all"), with [title]. */
    @Serializable data class Browse(val type: String = "movie", val path: String? = null, val title: String? = null) : Route
    @Serializable data object Search : Route

    /** [type] null = all. */
    @Serializable data class Library(val type: String? = null) : Route
    /** The My list tab (replaced Library in the navigation). */
    @Serializable data object MyList : Route
    /** [episode]: open a show's page on this episode (its season selected, the episode focused). TV only. */
    @Serializable data class Detail(val itemId: String, val episode: String? = null) : Route
    @Serializable data class Sources(val itemId: String) : Route

    /** A cast/crew member: bio + filmography. [name]/[image] show while it loads. */
    @Serializable data class Person(val personId: String, val name: String? = null, val image: String? = null) : Route

    /** [startPositionMs] null = server resume position; 0 = start over. */
    @Serializable data class Player(val itemId: String, val sourceId: String? = null, val startPositionMs: Long? = null) : Route
    @Serializable data object Requests : Route

    /** Phone only: downloaded and downloading titles (works offline). */
    @Serializable data object Downloads : Route
    @Serializable data object Settings : Route

    /** Lists from MDBList that become rows on Home (from Settings). */
    @Serializable data object Lists : Route

    /** Change the server address (from Settings). The first-run screen is shown by the root, not navigated to. */
    @Serializable data object ServerAddress : Route

    /** The licence text (from Settings → About). */
    @Serializable data object Licence : Route

    /** Subtitle size/colour/background/edge/position with a live preview (from Settings or the player). */
    @Serializable data object SubtitleAppearance : Route

    /** Phone only: approve a TV's device code (from a QR scan / manual entry). */
    @Serializable data class ApproveDevice(val userCode: String? = null) : Route
}
