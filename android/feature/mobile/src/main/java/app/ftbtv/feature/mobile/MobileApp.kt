package app.ftbtv.feature.mobile

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.util.Consumer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.player.CastController
import app.ftbtv.core.player.CastState
import app.ftbtv.core.ui.di.LocalAppContainer
import app.ftbtv.core.ui.di.appViewModel
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.feature.mobile.ui.MobileTheme
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.AppViewModel
import app.ftbtv.feature.mobile.cast.CastDialogs
import app.ftbtv.feature.mobile.cast.CastPlaybackState
import app.ftbtv.feature.mobile.cast.MiniController
import app.ftbtv.feature.mobile.cast.MobileCastController
import app.ftbtv.feature.mobile.nav.CastControlRoute
import app.ftbtv.feature.mobile.nav.MobileRoutes
import app.ftbtv.feature.mobile.nav.LoginRoute
import app.ftbtv.feature.mobile.nav.ServerRoute
import app.ftbtv.feature.mobile.player.findActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Snackbars from any screen. */
val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

/** Cast entry points for screens. */
class CastUi(
    val state: CastState,
    val playback: CastPlaybackState,
    val controller: MobileCastController?,
    /** Top-bar Cast button: route chooser, or the expanded controller while casting. */
    val onButton: () -> Unit,
    /** Play [itemId] on the Cast device (asks for a device first if none is connected). */
    val castItem: (itemId: String, startPositionMs: Long?) -> Unit,
) {
    val connected: Boolean get() = state is CastState.Connected
}

/** `https://media.example.com/link?code=ABCD-1234` → "ABCD-1234". Only builds with a baked-in address receive such links. */
fun approveCodeFrom(intent: Intent?): String? {
    val data: Uri = intent?.data ?: return null
    if (data.path?.trimEnd('/') != "/link") return null
    return data.getQueryParameter("code")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
}

/** Entry point used by MainActivity on phones/tablets. */
@Composable
fun MobileApp() {
    MobileTheme {
        val app = ftViewModel { appViewModel() }
        val auth by app.authState.collectAsStateWithLifecycle()
        val needsServer by app.needsServer.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val activity = remember(context) { context.findActivity() }
        var pendingApprove by rememberSaveable { mutableStateOf(approveCodeFrom(activity?.intent)) }
        DisposableEffect(activity) {
            val listener = Consumer<Intent> { i -> approveCodeFrom(i)?.let { pendingApprove = it } }
            activity?.addOnNewIntentListener(listener)
            onDispose { activity?.removeOnNewIntentListener(listener) }
        }
        val snackbar = remember { SnackbarHostState() }
        CompositionLocalProvider(LocalSnackbar provides snackbar) {
            Surface(Modifier.fillMaxSize(), color = FtColors.Background) {
                val a = auth
                when {
                    a is AuthState.Loading -> Splash()
                    needsServer -> ServerRoute(onDone = null)
                    a is AuthState.SignedOut -> LoginRoute(
                        notice = AppViewModel.signOutMessage(a.reason)
                            ?: pendingApprove?.let { "Sign in to approve your TV ($it)." },
                    )
                    a is AuthState.SignedIn -> MobileShell(pendingApprove) { pendingApprove = null }
                }
            }
        }
    }
}

@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize().background(FtColors.Background), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = FtColors.Accent)
    }
}

private data class Tab(val label: String, val icon: ImageVector, val route: Route, val matches: (NavDestination) -> Boolean)

private val tabs = listOf(
    Tab("Home", Icons.Rounded.Home, Route.Home) { d -> d.hierarchy.any { it.hasRoute(Route.Home::class) } },
    Tab("Search", Icons.Rounded.Search, Route.Search) { d -> d.hierarchy.any { it.hasRoute(Route.Search::class) } },
    Tab("My list", Icons.Rounded.VideoLibrary, Route.MyList) { d -> d.hierarchy.any { it.hasRoute(Route.MyList::class) } },
    Tab("Requests", Icons.Rounded.Inbox, Route.Requests) { d -> d.hierarchy.any { it.hasRoute(Route.Requests::class) } },
    Tab("Profile", Icons.Rounded.Person, Route.Settings) { d -> d.hierarchy.any { it.hasRoute(Route.Settings::class) } },
)

private fun NavDestination?.isFullScreen(): Boolean = this != null && (
    hasRoute(Route.Player::class) || hasRoute(CastControlRoute::class) || hasRoute(Route.ApproveDevice::class) ||
        hasRoute(Route.ServerAddress::class)
    )

fun NavHostController.navigateTab(route: Route) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun MobileShell(pendingApprove: String?, onApproveHandled: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val nav = rememberNavController()
    val snackbar = LocalSnackbar.current
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination

    val castController = container.castController as? MobileCastController
    val castState by (castController?.state ?: CastController.NoOp.state).collectAsStateWithLifecycle()
    val castPlayback by (castController?.playback ?: idleCast).collectAsStateWithLifecycle()

    fun openCastControl() {
        if (nav.currentDestination?.hasRoute(CastControlRoute::class) != true) nav.navigate(CastControlRoute) { launchSingleTop = true }
    }
    val castUi = CastUi(
        state = castState,
        playback = castPlayback,
        controller = castController,
        onButton = {
            if (castState is CastState.Connected && castPlayback.active) openCastControl()
            else CastDialogs.show(context, castState)
        },
        castItem = { id, start ->
            castController?.castItem(id, start)
            if (castState is CastState.Connected) openCastControl() else CastDialogs.show(context, castState)
        },
    )

    // A pending cast request started after the user picked a device → show the expanded controller.
    var wasActive by remember { mutableStateOf(castPlayback.active) }
    LaunchedEffect(castPlayback.active) {
        if (castPlayback.active && !wasActive && nav.currentDestination?.hasRoute(Route.Player::class) != true) openCastControl()
        wasActive = castPlayback.active
    }
    // Session dropped while casting: offer to continue on the phone.
    LaunchedEffect(castPlayback.disconnectedHandoff) {
        val h = castPlayback.disconnectedHandoff ?: return@LaunchedEffect
        castController?.clearDisconnectedHandoff()
        val r = snackbar.showSnackbar("Casting ended", actionLabel = "Continue here", duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) nav.navigate(Route.Player(h.itemId, startPositionMs = h.positionMs))
    }
    LaunchedEffect(castPlayback.message) {
        val m = castPlayback.message ?: return@LaunchedEffect
        castController?.messageShown()
        snackbar.showSnackbar(m)
    }
    // Deep link …/link?code= → approve screen.
    LaunchedEffect(pendingApprove) {
        if (pendingApprove != null) {
            nav.navigate(Route.ApproveDevice(pendingApprove))
            onApproveHandled()
        }
    }

    val fullScreen = destination.isFullScreen()
    val showMini = castPlayback.active && !fullScreen
    Scaffold(
        containerColor = FtColors.Background,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            MobileBottomBar(
                showMini = showMini, showNav = !fullScreen, cast = castPlayback,
                selectedTab = tabs.indexOfFirst { t -> destination?.let(t.matches) == true },
                onTab = { nav.navigateTab(tabs[it].route) },
                onMiniOpen = ::openCastControl,
                onMiniToggle = { castController?.togglePlayPause() },
                onMiniStop = { castController?.stopCasting() },
            )
        },
    ) { padding ->
        NavHost(nav, startDestination = Route.Home, modifier = Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            MobileRoutes.register(this, nav, castUi)
        }
    }
}

private val idleCast: StateFlow<CastPlaybackState> = MutableStateFlow(CastPlaybackState())

/** Mini controller (while casting) stacked on the bottom navigation. */
@Composable
fun MobileBottomBar(
    showMini: Boolean,
    showNav: Boolean,
    cast: CastPlaybackState,
    selectedTab: Int,
    onTab: (Int) -> Unit,
    onMiniOpen: () -> Unit = {},
    onMiniToggle: () -> Unit = {},
    onMiniStop: () -> Unit = {},
) {
    Column {
        AnimatedVisibility(showMini, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            MiniController(cast, onOpen = onMiniOpen, onTogglePlay = onMiniToggle, onStop = onMiniStop)
        }
        if (showNav) {
            NavigationBar(containerColor = FtColors.Surface) {
                tabs.forEachIndexed { i, tab ->
                    val selected = i == selectedTab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { onTab(i) },
                        icon = { Icon(tab.icon, null) },
                        label = { Text(tab.label, style = FtType.caption.copy(color = if (selected) FtColors.TextPrimary else FtColors.TextSecondary)) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = FtColors.OnAccent, indicatorColor = FtColors.Accent,
                            unselectedIconColor = FtColors.TextSecondary,
                        ),
                    )
                }
            }
        }
    }
}
