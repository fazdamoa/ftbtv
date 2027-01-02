package app.ftbtv.feature.tv

import app.ftbtv.feature.tv.ui.rememberVoiceSearch
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.tv.material3.Text
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.feature.tv.ui.Toast
import kotlinx.coroutines.delay
import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.model.Card
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.ui.di.LocalAppContainer
import app.ftbtv.core.ui.di.appViewModel
import app.ftbtv.core.ui.di.browseViewModel
import app.ftbtv.core.ui.di.detailViewModel
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.homeViewModel
import app.ftbtv.core.ui.di.myListViewModel
import app.ftbtv.core.ui.di.loginViewModel
import app.ftbtv.core.ui.di.mediaTypeOf
import app.ftbtv.core.ui.di.personViewModel
import app.ftbtv.core.ui.di.listsViewModel
import app.ftbtv.core.ui.di.playerViewModel
import app.ftbtv.feature.tv.detail.TvPersonContent
import app.ftbtv.core.ui.di.requestsViewModel
import app.ftbtv.core.ui.di.searchViewModel
import app.ftbtv.core.ui.di.serverSetupViewModel
import app.ftbtv.core.ui.di.settingsViewModel
import app.ftbtv.core.ui.di.sourcesViewModel
import app.ftbtv.core.ui.components.VideoSurface
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.components.FtLogo
import app.ftbtv.core.ui.components.FtLogoSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.vm.AppViewModel
import app.ftbtv.feature.tv.account.ListsActions
import app.ftbtv.feature.tv.account.ListsContent
import app.ftbtv.feature.tv.account.JobTitlesViewModel
import app.ftbtv.feature.tv.account.RequestsContent
import app.ftbtv.feature.tv.account.SettingsActions
import app.ftbtv.feature.tv.account.LicenceContent
import app.ftbtv.feature.tv.account.SettingsContent
import app.ftbtv.core.ui.di.rememberLicence
import app.ftbtv.feature.tv.account.SubtitleAppearanceContent
import app.ftbtv.feature.tv.browse.BrowseContent
import app.ftbtv.feature.tv.browse.SearchContent
import app.ftbtv.feature.tv.detail.DetailActions
import app.ftbtv.feature.tv.detail.DetailContent
import app.ftbtv.feature.tv.home.HomeCardActions
import app.ftbtv.feature.tv.home.HomeContent
import app.ftbtv.feature.tv.login.LoginActions
import app.ftbtv.feature.tv.login.LoginContent
import app.ftbtv.feature.tv.login.ServerActions
import app.ftbtv.feature.tv.login.ServerContent
import app.ftbtv.feature.tv.player.ArtCache
import app.ftbtv.feature.tv.player.PlayerActions
import app.ftbtv.feature.tv.player.PlayerContent
import app.ftbtv.feature.tv.shell.RailScaffold
import app.ftbtv.feature.tv.shell.TopDest
import app.ftbtv.feature.tv.ui.FtTvTheme
import app.ftbtv.feature.tv.ui.Spinner

/** Entry point used by MainActivity on TV. */
@Composable
fun TvApp() {
    FtTvTheme {
        val app = ftViewModel { appViewModel() }
        val auth by app.authState.collectAsStateWithLifecycle()
        val needsServer by app.needsServer.collectAsStateWithLifecycle()
        Box(Modifier.fillMaxSize().background(FtColors.Background)) {
            val a = auth
            when {
                a is AuthState.Loading -> Splash()
                needsServer -> ServerRoute(onDone = null)
                a is AuthState.SignedOut -> LoginRoute(AppViewModel.signOutMessage(a.reason))
                a is AuthState.SignedIn -> TvMain()
            }
        }
    }
}

@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        FtLogo(FtLogoSize.hero * 1.5f)
    }
}

@Composable
private fun LoginRoute(signOutMessage: String?) {
    val vm = ftViewModel { loginViewModel() }
    val s by vm.state.collectAsStateWithLifecycle()
    var changeServer by rememberSaveable { mutableStateOf(false) }
    if (changeServer) {
        ServerRoute(onDone = { changeServer = false })
        return
    }
    LoginContent(
        s,
        LoginActions(
            onMode = vm::setMode, onUsername = vm::onUsername, onPassword = vm::onPassword, onSubmit = vm::submit,
            onNewCode = vm::startDeviceLogin, onChangeServer = { changeServer = true }, onDemo = vm::enterDemoMode,
        ),
        signOutMessage = signOutMessage,
    )
}

/**
 * The server address screen. [onDone] null = first run: it can't be dismissed, and the root moves on by itself once an
 * address is saved.
 */
@Composable
private fun ServerRoute(signedIn: Boolean = false, onDone: (() -> Unit)?) {
    val vm = ftViewModel { serverSetupViewModel() }
    val login = ftViewModel { loginViewModel() }
    val s by vm.state.collectAsStateWithLifecycle()
    val demo = login.state.collectAsStateWithLifecycle().value.demoAvailable
    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!opened) { vm.reset(); opened = true } }
    if (onDone != null) {
        BackHandler(onBack = onDone)
        LaunchedEffect(s.connected, opened) { if (opened && vm.state.value.connected) onDone() }
    }
    ServerContent(
        s, ServerActions(vm::onAddress, vm::connect, vm::useHttp, onCancel = onDone, onDemo = if (onDone == null && demo) login::enterDemoMode else null),
        signedIn = signedIn,
    )
}

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The rail's section for the current destination, or null when the destination is pushed (Detail, Player, See all). */
private fun topDestOf(entry: androidx.navigation.NavBackStackEntry?): TopDest? {
    val d = entry?.destination ?: return null
    return when {
        d.hasRoute<Route.Home>() -> TopDest.Home
        d.hasRoute<Route.Search>() -> TopDest.Search
        d.hasRoute<Route.MyList>() -> TopDest.MyList
        d.hasRoute<Route.Requests>() -> TopDest.Requests
        d.hasRoute<Route.Settings>() -> TopDest.Settings
        d.hasRoute<Route.Browse>() -> {
            val r = entry.toRoute<Route.Browse>()
            if (r.path != null) null else if (r.type == MediaType.Show.wire) TopDest.Shows else TopDest.Movies
        }
        else -> null
    }
}

private fun TopDest.route(): Route = when (this) {
    TopDest.Home -> Route.Home
    TopDest.Search -> Route.Search
    TopDest.Movies -> Route.Browse(MediaType.Movie.wire)
    TopDest.Shows -> Route.Browse(MediaType.Show.wire)
    TopDest.MyList -> Route.MyList
    TopDest.Requests -> Route.Requests
    TopDest.Settings -> Route.Settings
}

/** How long "Press Back again to exit" waits for the second press. */
private const val EXIT_CONFIRM_MS = 3_000L

private fun NavHostController.openTop(dest: TopDest) {
    if (dest == TopDest.Home) popBackStack<Route.Home>(inclusive = false)
    else navigate(dest.route()) { popUpTo<Route.Home>() }
}

/** Episodes open their show's page on that episode (season selected, episode focused and previewed). */
private fun NavHostController.openDetail(card: Card) {
    ArtCache.put(card)
    val showId = ItemIds.showIdOf(card.id)
    if (ItemIds.kindOf(card.id) == ItemKind.Episode && showId != null) navigate(Route.Detail(showId, episode = card.id))
    else navigate(Route.Detail(card.id))
}

private fun NavHostController.play(card: Card) {
    ArtCache.put(card)
    navigate(Route.Player(card.id))
}

@Composable
private fun TvMain() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val top = topDestOf(entry)
    var railFocused by remember { mutableStateOf(false) }
    var exitArmed by remember { mutableStateOf(false) }
    val railRequesters = remember { TopDest.entries.associateWith { FocusRequester() } }
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    Box(Modifier.fillMaxSize().background(FtColors.Background)) {
        RailScaffold(
            top = top,
            onOpen = { nav.openTop(it) },
            requesters = railRequesters,
            onRailFocusChanged = { railFocused = it },
        ) {
            NavHost(
                navController = nav,
                startDestination = Route.Home,
                enterTransition = { fadeIn(tween(160)) },
                exitTransition = { fadeOut(tween(120)) },
                popEnterTransition = { fadeIn(tween(160)) },
                popExitTransition = { fadeOut(tween(120)) },
            ) {
                composable<Route.Home> {
                    val vm = ftViewModel { homeViewModel() }
                    val s by vm.state.collectAsStateWithLifecycle()
                    HomeContent(
                        s,
                        onOpen = nav::openDetail,
                        onPlay = nav::play,
                        onSeeAll = { row ->
                            val type = if (row.id.contains("show", ignoreCase = true)) MediaType.Show else MediaType.Movie
                            nav.navigate(Route.Browse(type.wire, row.browse, row.title))
                        },
                        onRetry = vm::retry,
                        details = vm.details.collectAsStateWithLifecycle().value,
                        onNeedDetail = vm::loadDetail,
                        cardActions = HomeCardActions(vm::markWatched, vm::stopWatching, vm::messageShown, vm::toggleMood, vm::newPicks),
                    )
                }
                composable<Route.Browse> { e ->
                    val r = e.toRoute<Route.Browse>()
                    val vm = ftViewModel(key = "browse:${r.type}:${r.path}") { browseViewModel(mediaTypeOf(r.type) ?: MediaType.Movie, r.path, r.title) }
                    val s by vm.state.collectAsStateWithLifecycle()
                    BrowseContent(s, nav::openDetail, vm::setSort, vm::setGenre, vm::loadMore, vm::retry)
                }
                composable<Route.MyList> {
                    val vm = ftViewModel(key = "mylist") { myListViewModel() }
                    val s by vm.state.collectAsStateWithLifecycle()
                    HomeContent(
                        s,
                        onOpen = nav::openDetail,
                        onPlay = nav::play,
                        onSeeAll = { row -> nav.navigate(Route.Browse(MediaType.Movie.wire, row.browse, row.title)) },
                        onRetry = vm::retry,
                        details = vm.details.collectAsStateWithLifecycle().value,
                        onNeedDetail = vm::loadDetail,
                        cardActions = HomeCardActions(vm::markWatched, vm::stopWatching, vm::messageShown),
                        emptyTitle = "Your list is empty",
                        emptyMessage = "Add titles to your watchlist or follow a show. What you watch shows up here too.",
                    )
                }
                composable<Route.Search> {
                    val vm = ftViewModel { searchViewModel() }
                    val popularVm = ftViewModel(key = "popular") { browseViewModel(MediaType.Movie, "/v1/browse/movie?sort=trending", "Popular") }
                    val s by vm.state.collectAsStateWithLifecycle()
                    val popular by popularVm.state.collectAsStateWithLifecycle()
                    val voice = rememberVoiceSearch(onResult = vm::onQuery)
                    SearchContent(
                        s, s.recent, popular.list,
                        onQuery = vm::onQuery,
                        onOpen = { card -> vm.rememberQuery(); nav.openDetail(card) },
                        onLoadMore = vm::loadMore,
                        onRetry = vm::retry,
                        onVoice = voice,
                        onClearRecent = vm::clearRecent,
                    )
                }
                composable<Route.Detail> { e -> e.toRoute<Route.Detail>().let { r -> DetailRoute(nav, r.itemId, r.episode) } }
                composable<Route.Person> { e ->
                    val r = e.toRoute<Route.Person>()
                    val vm = ftViewModel(key = r.personId) { personViewModel(r.personId) }
                    val s by vm.state.collectAsStateWithLifecycle()
                    TvPersonContent(s, r.name, r.image, onOpen = nav::openDetail, onRetry = vm::retry)
                }
                composable<Route.Player> { e -> PlayerRoute(nav, e.toRoute()) }
                composable<Route.Requests> {
                    val vm = ftViewModel { requestsViewModel() }
                    val container = LocalAppContainer.current
                    val titlesVm = ftViewModel { JobTitlesViewModel(container.data.catalogRepository) }
                    val s by vm.state.collectAsStateWithLifecycle()
                    val titles by titlesVm.titles.collectAsStateWithLifecycle()
                    LaunchedEffect(s.jobs) { titlesVm.ensure(s.jobs.map { it.itemId }) }
                    RequestsContent(s, titles, onOpen = { nav.navigate(Route.Detail(it)) }, onRefresh = vm::refresh)
                }
                composable<Route.SubtitleAppearance> {
                    val vm = ftViewModel { settingsViewModel() }
                    val s by vm.state.collectAsStateWithLifecycle()
                    SubtitleAppearanceContent(s.settings.subtitleStyle, vm::setSubtitleStyle)
                }
                composable<Route.Lists> {
                    val vm = ftViewModel { listsViewModel() }
                    val s by vm.state.collectAsStateWithLifecycle()
                    ListsContent(
                        s, ListsActions(vm::onQuery, vm::add, vm::addLink, vm::remove, vm::move, vm::retry, vm::retrySearch, vm::messageShown),
                        onVoice = rememberVoiceSearch("Search lists", vm::onQuery),
                    )
                }
                composable<Route.Licence> { LicenceContent(rememberLicence()) }
                composable<Route.ServerAddress> { ServerRoute(signedIn = true, onDone = { nav.popBackStack() }) }
                composable<Route.Settings> {
                    val vm = ftViewModel { settingsViewModel() }
                    val s by vm.state.collectAsStateWithLifecycle()
                    DisposableEffect(vm) { vm.setVisible(true); onDispose { vm.setVisible(false) } }
                    SettingsContent(
                        s,
                        SettingsActions(
                            onQuality = vm::setQuality, onAutoplay = vm::setAutoplayNext, onPassthrough = vm::setAudioPassthrough,
                            onTunneling = vm::setTunneling, onMatchFrameRate = vm::setMatchFrameRate, onSubtitlesEnabled = vm::setSubtitlesEnabled,
                            onAudioLanguage = vm::setPreferredAudioLanguage, onSubtitleLanguage = vm::setPreferredSubtitleLanguage,
                            onSubtitleAppearance = { nav.navigate(Route.SubtitleAppearance) },
                            onAutoDownloadSubtitles = vm::setAutoDownloadSubtitles,
                            onLists = { nav.navigate(Route.Lists) },
                            onServer = { nav.navigate(Route.ServerAddress) }, onLicence = { nav.navigate(Route.Licence) }, onDemoMode = vm::setDemoMode, onRevokeSession = vm::revokeSession,
                            onSignOut = vm::signOut, onCheckUpdate = vm::checkForUpdate,
                            onInstallUpdate = vm::installUpdate,
                            onMessageShown = vm::messageShown,
                        ),
                    )
                }
            }
        }
        if (top != null) {
            // Back on a top-level screen: content → menu → Home → "Press Back again to exit" → exit.
            BackHandler {
                when {
                    !railFocused -> {
                        val moved = runCatching { railRequesters.getValue(top).requestFocus() }.getOrDefault(false)
                        if (!moved) focusManager.moveFocus(FocusDirection.Left)
                    }
                    top != TopDest.Home -> nav.openTop(TopDest.Home)
                    exitArmed -> context.findActivity()?.finish()
                    else -> exitArmed = true
                }
            }
        }
        if (exitArmed) {
            Toast("Press Back again to exit", Modifier.align(Alignment.BottomCenter).padding(bottom = FtSpacing.xxl))
            LaunchedEffect(Unit) { delay(EXIT_CONFIRM_MS); exitArmed = false }
        }
        // Moving anywhere else cancels a pending exit.
        LaunchedEffect(top, railFocused) { if (top != TopDest.Home || !railFocused) exitArmed = false }
    }
}

@Composable
private fun DetailRoute(nav: NavHostController, itemId: String, episode: String? = null) {
    val vm = ftViewModel(key = itemId) { detailViewModel(itemId, season = episode?.let { ItemIds.seasonEpisodeOf(it)?.first }) }
    val s by vm.state.collectAsStateWithLifecycle()
    var versionsOf by rememberSaveable { mutableStateOf<String?>(null) } // this title's or one of its episodes'
    val item = s.item
    // Playable kinds in the library: fetch versions up front for the resolution badge (cheap, no search).
    val prefetch = item != null && item.kind != ItemKind.Show && item.inLibrary
    val sourcesId = versionsOf ?: itemId.takeIf { prefetch }
    val sourcesVm = sourcesId?.let { id -> ftViewModel(key = "sources:$id") { sourcesViewModel(id) } }
    val sources = sourcesVm?.state?.collectAsStateWithLifecycle()?.value
    if (versionsOf != null) BackHandler { versionsOf = null }
    DetailContent(
        state = s,
        sources = if (versionsOf != null) sources else null,
        bestSource = if (sourcesId == itemId) sources?.sources?.firstOrNull { it.playable } else null,
        initialFocusKey = episode?.let { FocusKeys.episode(it) },
        actions = DetailActions(
            onPlay = { id, start ->
                item?.let { if (id == it.id) ArtCache.put(it) else ArtCache.put(id, it) }
                nav.navigate(Route.Player(id, startPositionMs = start))
            },
            onVersions = { versionsOf = itemId },
            onEpisodeVersions = { versionsOf = it },
            onCloseVersions = { versionsOf = null },
            onPickSource = { src ->
                val id = versionsOf ?: itemId
                versionsOf = null
                item?.let { if (id == it.id) ArtCache.put(it) else ArtCache.put(id, it) }
                nav.navigate(Route.Player(id, sourceId = src.sourceId))
            },
            onRetrySources = { sourcesVm?.retry() },
            onToggleWatchlist = vm::toggleWatchlist,
            onToggleFollow = vm::toggleFollow,
            onToggleWatched = vm::toggleWatched,
            onSetWatched = vm::setWatched,
            onSelectSeason = vm::selectSeason,
            onRequest = vm::request,
            onOpen = nav::openDetail,
            onOpenShow = { nav.navigate(Route.Detail(it)) },
            onPerson = { p -> p.id?.let { nav.navigate(Route.Person(it, p.name, p.image)) } },
            onRetry = vm::retry,
            onMessageShown = vm::messageShown,
        ),
    )
}

@Composable
private fun PlayerRoute(nav: NavHostController, route: Route.Player) {
    val vm = ftViewModel(key = "${route.itemId}|${route.sourceId}|${route.startPositionMs}") {
        playerViewModel(route.itemId, route.sourceId, route.startPositionMs)
    }
    val s by vm.state.collectAsStateWithLifecycle()
    val currentItem = s.playback.itemId ?: route.itemId
    var versionsRequested by remember { mutableStateOf(false) }
    val sourcesVm = if (versionsRequested) ftViewModel(key = "sources:$currentItem") { sourcesViewModel(currentItem) } else null
    val sources = sourcesVm?.state?.collectAsStateWithLifecycle()?.value

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.onBackground() }
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    MatchFrameRate(vm)

    PlayerContent(
        state = s,
        art = ArtCache.get(currentItem) ?: ArtCache.get(route.itemId),
        sources = sources,
        video = { VideoSurface(vm.player, Modifier.fillMaxSize(), subtitleStyle = s.subtitleStyle, tv = true) },
        actions = PlayerActions(
            onTogglePlayPause = vm::togglePlayPause,
            onSeekTo = vm::seekTo,
            onSeekBy = vm::seekBy,
            onSelectAudio = vm::selectAudio,
            onSelectSubtitle = vm::selectSubtitle,
            onRetry = vm::retry,
            onPlayNext = vm::playNext,
            onDismissUpNext = vm::dismissUpNext,
            onRequest = vm::request,
            onExit = { nav.popBackStack() },
            onOpenVersions = { versionsRequested = true; sourcesVm?.retry() },
            onPickSource = { src ->
                nav.navigate(Route.Player(currentItem, src.sourceId, s.playback.positionMs)) {
                    popUpTo<Route.Player> { inclusive = true }
                }
            },
            onRetrySources = { sourcesVm?.retry() },
            onMessageShown = vm::messageShown,
            onSearchOnline = vm::searchOnlineSubtitles,
            onPickOnline = { r, done -> vm.pickOnlineSubtitle(r, done) },
            onSubtitleStyle = vm::setSubtitleStyle,
            onSubtitleDelay = vm::adjustSubtitleDelay,
            onResetSubtitleDelay = vm::resetSubtitleDelay,
        ),
    )
}

/**
 * Settings → Match frame rate: once the video track is known, switch the display to a refresh rate that's a
 * whole multiple of the film's frame rate (no 3:2 judder), pausing ~2 s while the TV re-syncs HDMI, and put the
 * original mode back when the player closes.
 */
@Composable
private fun MatchFrameRate(vm: app.ftbtv.core.ui.vm.PlayerViewModel) {
    val container = app.ftbtv.core.ui.di.LocalAppContainer.current
    val enabled = container.data.settingsStore.settings.collectAsStateWithLifecycle().value.matchFrameRate
    val activity = LocalView.current.context.findActivity() ?: return
    val player = vm.player ?: return
    val matcher = remember(activity) { app.ftbtv.core.player.FrameRateMatcher(activity) }
    var fps by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(player) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                fps = matcher.selectedFrameRate(player)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            matcher.restore()
        }
    }
    LaunchedEffect(fps, enabled) {
        val f = fps
        if (!enabled) { matcher.restore(); return@LaunchedEffect }
        if (f != null && matcher.match(f)) {
            val wasPlaying = player.playWhenReady
            player.pause()
            kotlinx.coroutines.delay(2_000)
            if (wasPlaying) player.play()
        }
    }
}
