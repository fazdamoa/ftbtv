package app.ftbtv.desktop.shell

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.ftbtv.core.model.User
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.desktop.browse.BrowseScreen
import app.ftbtv.desktop.detail.DetailScreen
import app.ftbtv.desktop.detail.PersonScreen
import app.ftbtv.desktop.home.HomeScreen
import app.ftbtv.desktop.player.playerGraph
import app.ftbtv.desktop.requests.RequestsScreen
import app.ftbtv.desktop.search.SearchFocus
import app.ftbtv.desktop.search.SearchScreen
import app.ftbtv.desktop.settings.settingsGraph
import app.ftbtv.desktop.window.AppShortcuts

/**
 * Signed-in shell: nav rail on the left, NavHost on the right. Each destination is one `composable<Route.X>` entry
 * calling a screen in its own package (home/, browse/, detail/, …).
 *
 * Back (Backspace outside text fields, Esc, Alt+Left, mouse back button) is handled here: an open panel registered
 * with [BackHandler] closes first, otherwise the back stack pops. The rail is hidden on the Player.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Shell(user: User, nav: NavHostController = rememberNavController()) {
    val entry by nav.currentBackStackEntryAsState()
    val dispatcher = remember { BackDispatcher() }
    val rootFocus = remember { FocusRequester() }
    fun goBack(): Boolean = dispatcher.dispatch() || nav.back()
    val inPlayer = entry?.destination?.hasRoute<Route.Player>() == true

    CompositionLocalProvider(LocalBackDispatcher provides dispatcher) {
        Box(
            Modifier.fillMaxSize()
                .onPointerEvent(PointerEventType.Press) { e -> if (e.button == PointerButton.Back) goBack() }
                .onKeyEvent { e -> isBackKey(e) && goBack() }
                // Fallback focus target so the keys above work before anything else has focus.
                .focusRequester(rootFocus)
                .focusable()
                .testTag("shell"),
        ) {
            ShellFrame(selected = Section.of(entry), onSection = { nav.openSection(it) }, user = user, showRail = !inPlayer) {
                NavHost(
                    nav,
                    startDestination = Route.Home,
                    enterTransition = { fadeIn(tween(160)) },
                    exitTransition = { fadeOut(tween(120)) },
                    popEnterTransition = { fadeIn(tween(160)) },
                    popExitTransition = { fadeOut(tween(120)) },
                ) {
                    composable<Route.Home> {
                        HomeScreen(
                            onOpen = { card -> nav.navigate(Route.Detail(card.id)) },
                            onPlay = { card -> nav.navigate(playRoute(card.id)) },
                            onSeeAll = { row -> nav.navigate(seeAllRoute(row)) },
                        )
                    }
                    composable<Route.Browse> { e ->
                        val r = e.toRoute<Route.Browse>()
                        BrowseScreen(r, onOpen = { nav.navigate(Route.Detail(it.id)) }, onBack = if (r.path != null) ({ nav.back() }) else null)
                    }
                    composable<Route.Search> { SearchScreen(onOpen = { nav.navigate(Route.Detail(it.id)) }) }
                    composable<Route.MyList> {
                        HomeScreen(
                            onOpen = { card -> nav.navigate(Route.Detail(card.id)) },
                            onPlay = { card -> nav.navigate(playRoute(card.id)) },
                            onSeeAll = { row -> nav.navigate(seeAllRoute(row)) },
                            myList = true,
                        )
                    }
                    composable<Route.Requests> { RequestsScreen(onOpen = { nav.navigate(Route.Detail(it)) }) }
                    settingsGraph(user, nav) // settings/SettingsGraph.kt
                    composable<Route.Detail> { e ->
                        DetailScreen(e.toRoute<Route.Detail>().itemId, onNavigate = { nav.navigate(it) }, onBack = { nav.back() })
                    }
                    composable<Route.Person> { e ->
                        PersonScreen(e.toRoute<Route.Person>(), onOpen = { nav.navigate(Route.Detail(it.id)) }, onBack = { nav.back() })
                    }
                    playerGraph(nav) // player/PlayerGraph.kt
                }
            }
        }
    }
    // Ctrl+F (window shortcut, window/AppShortcuts.kt): open Search and focus its field.
    DisposableEffect(nav) {
        AppShortcuts.onSearch = {
            SearchFocus.request()
            nav.openSection(Section.Search)
        }
        onDispose { AppShortcuts.onSearch = null }
    }
    // Each new screen starts with the root focused (keyboard Back works at once); screens that want a field focused
    // (Search) request it a frame later.
    LaunchedEffect(entry?.id) { runCatching { rootFocus.requestFocus() } }
}

/** The rail + content layout without navigation state (also used by screenshot tests). */
@Composable
fun ShellFrame(
    selected: Section?,
    onSection: (Section) -> Unit,
    user: User? = null,
    showRail: Boolean = true,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(FtColors.Background)) {
        val expanded = maxWidth >= ExpandedRailBreakpoint
        Row(Modifier.fillMaxSize()) {
            if (showRail) NavRail(selected, onSection, user, expanded)
            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
        }
    }
}
