package app.ftbtv.feature.mobile.nav

import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.ftbtv.core.model.CardFields
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.ui.di.LocalAppContainer
import app.ftbtv.core.ui.di.approveDeviceViewModel
import app.ftbtv.core.ui.di.browseViewModel
import app.ftbtv.core.ui.di.listsViewModel
import app.ftbtv.core.ui.di.detailViewModel
import app.ftbtv.core.ui.di.downloadsViewModel
import app.ftbtv.core.ui.di.itemDownloadViewModel
import app.ftbtv.feature.mobile.downloads.DownloadSheetActions
import app.ftbtv.feature.mobile.downloads.DownloadSheetContent
import app.ftbtv.feature.mobile.downloads.DownloadsActions
import app.ftbtv.feature.mobile.downloads.DownloadsContent
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.homeViewModel
import app.ftbtv.core.ui.di.myListViewModel
import app.ftbtv.core.ui.di.personViewModel
import app.ftbtv.feature.mobile.detail.PersonActions
import app.ftbtv.feature.mobile.detail.PersonContent
import app.ftbtv.core.ui.di.loginViewModel
import app.ftbtv.core.ui.di.mediaTypeOf
import app.ftbtv.core.ui.di.requestsViewModel
import app.ftbtv.core.ui.di.searchViewModel
import app.ftbtv.core.ui.di.serverSetupViewModel
import app.ftbtv.core.ui.di.settingsViewModel
import app.ftbtv.core.ui.di.sourcesViewModel
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.feature.mobile.CastUi
import app.ftbtv.feature.mobile.LocalSnackbar
import app.ftbtv.feature.mobile.account.RequestsActions
import app.ftbtv.feature.mobile.account.RequestsContent
import app.ftbtv.feature.mobile.account.ListsActions
import app.ftbtv.feature.mobile.ui.rememberVoiceSearch
import app.ftbtv.feature.mobile.account.ListsContent
import app.ftbtv.feature.mobile.account.SettingsActions
import app.ftbtv.feature.mobile.account.SettingsContent
import app.ftbtv.feature.mobile.account.LicenceContent
import app.ftbtv.feature.mobile.account.SubtitleAppearanceContent
import app.ftbtv.core.ui.di.rememberLicence
import androidx.compose.ui.platform.LocalUriHandler
import app.ftbtv.feature.mobile.detail.ReviewSheetContent
import app.ftbtv.feature.mobile.cast.CastControlActions
import app.ftbtv.feature.mobile.cast.CastControlContent
import app.ftbtv.feature.mobile.cast.CastPlaybackState
import app.ftbtv.feature.mobile.catalog.BrowseActions
import app.ftbtv.feature.mobile.catalog.BrowseContent
import app.ftbtv.feature.mobile.catalog.SearchActions
import app.ftbtv.feature.mobile.catalog.SearchContent
import app.ftbtv.feature.mobile.detail.DetailActions
import app.ftbtv.feature.mobile.detail.DetailContent
import app.ftbtv.feature.mobile.detail.VersionsSheetContent
import app.ftbtv.feature.mobile.home.HomeActions
import app.ftbtv.feature.mobile.home.HomeContent
import app.ftbtv.feature.mobile.login.ApproveDeviceContent
import app.ftbtv.feature.mobile.login.LoginActions
import app.ftbtv.feature.mobile.login.LoginContent
import app.ftbtv.feature.mobile.login.ServerActions
import app.ftbtv.feature.mobile.login.ServerContent
import app.ftbtv.feature.mobile.navigateTab
import app.ftbtv.feature.mobile.player.PlayerScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

/** Phone-only destination: the expanded Cast controller. */
@Serializable data object CastControlRoute

@Composable
fun LoginRoute(notice: String?) {
    val vm = ftViewModel { loginViewModel() }
    val s by vm.state.collectAsStateWithLifecycle()
    var changeServer by rememberSaveable { mutableStateOf(false) }
    if (changeServer) {
        ServerRoute(onDone = { changeServer = false })
        return
    }
    LoginContent(
        s,
        LoginActions(vm::setMode, vm::onUsername, vm::onPassword, vm::onInviteCode, vm::submit, { changeServer = true }, vm::enterDemoMode),
        notice = notice,
    )
}

/**
 * The server address screen. [onDone] null = first run: it can't be dismissed, and the root moves on by itself once an
 * address is saved.
 */
@Composable
fun ServerRoute(signedIn: Boolean = false, onDone: (() -> Unit)?) {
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
        s, ServerActions(vm::onAddress, vm::connect, vm::useHttp, onBack = onDone, onDemo = if (onDone == null && demo) login::enterDemoMode else null),
        signedIn = signedIn,
    )
}

object MobileRoutes {
    fun register(g: NavGraphBuilder, nav: NavHostController, cast: CastUi) = with(g) {
        fun openDetail(id: String) = nav.navigate(Route.Detail(id))
        fun play(id: String, start: Long? = null, sourceId: String? = null) {
            if (cast.connected) cast.castItem(id, start) else nav.navigate(Route.Player(id, sourceId, start))
        }

        composable<Route.Home> {
            val vm = ftViewModel { homeViewModel() }
            val s by vm.state.collectAsStateWithLifecycle()
            HomeContent(
                s, cast.state,
                HomeActions(
                    onOpen = { openDetail(it.id) },
                    onPlay = { play(it.id) },
                    onSeeAll = { row -> nav.navigate(Route.Browse(path = row.browse, title = row.title)) },
                    onRefresh = vm::refresh, onRetry = vm::retry,
                    onCast = cast.onButton,
                    onSearch = { nav.navigateTab(Route.Search) },
                    onDownloads = { nav.navigate(Route.Downloads) },
                    onMarkWatched = vm::markWatched, onStopWatching = vm::stopWatching,
                    onMood = vm::toggleMood, onNewPicks = vm::newPicks,
                ),
            )
            val snackbar = LocalSnackbar.current
            LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.messageShown() } }
        }

        composable<Route.Downloads> {
            val vm = ftViewModel { downloadsViewModel() }
            val s by vm.state.collectAsStateWithLifecycle()
            DownloadsContent(
                s,
                DownloadsActions(
                    onBack = { nav.popBackStack() },
                    // Downloaded files always play on the phone (the controller picks the local file).
                    onPlay = { nav.navigate(Route.Player(it)) },
                    onOpen = { openDetail(it) },
                    onDelete = vm::delete,
                ),
            )
        }

        composable<Route.Search> {
            val vm = ftViewModel { searchViewModel() }
            val s by vm.state.collectAsStateWithLifecycle()
            val voice = app.ftbtv.feature.mobile.ui.rememberVoiceSearch(onResult = vm::onQuery)
            SearchContent(
                s, cast.state,
                SearchActions(
                    onQuery = vm::onQuery, onOpen = { vm.rememberQuery(); openDetail(it.id) }, onLoadMore = vm::loadMore, onRetry = vm::retry,
                    onBrowse = { type, path, title -> nav.navigate(Route.Browse(type.wire, path, title)) },
                    onCast = cast.onButton,
                    onVoice = voice,
                    onRemoveRecent = vm::removeRecent,
                    onClearRecent = vm::clearRecent,
                ),
            )
        }

        composable<Route.MyList> {
            val vm = ftViewModel(key = "mylist") { myListViewModel() }
            val s by vm.state.collectAsStateWithLifecycle()
            HomeContent(
                s, cast.state,
                HomeActions(
                    onOpen = { openDetail(it.id) },
                    onPlay = { play(it.id) },
                    onSeeAll = { row -> nav.navigate(Route.Browse(path = row.browse, title = row.title)) },
                    onRefresh = vm::refresh, onRetry = vm::retry,
                    onCast = cast.onButton,
                    onSearch = { nav.navigateTab(Route.Search) },
                    onDownloads = { nav.navigate(Route.Downloads) },
                    onMarkWatched = vm::markWatched, onStopWatching = vm::stopWatching,
                ),
                title = "My list",
                empty = {
                    app.ftbtv.feature.mobile.ui.MessageState(
                        androidx.compose.material.icons.Icons.Rounded.BookmarkBorder, "Your list is empty",
                        body = "Add titles to your watchlist or follow a show. What you watch shows up here too.",
                    )
                },
            )
            val snackbar = LocalSnackbar.current
            LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.messageShown() } }
        }

        composable<Route.Browse> { entry ->
            val r = entry.toRoute<Route.Browse>()
            val key = "browse:${r.type}:${r.path}"
            val vm = ftViewModel(key) { browseViewModel(mediaTypeOf(r.type) ?: MediaType.Movie, r.path, r.title) }
            val s by vm.state.collectAsStateWithLifecycle()
            BrowseContent(
                s, cast.state,
                BrowseActions(vm::setType, vm::setSort, vm::setGenre, { openDetail(it.id) }, vm::loadMore, vm::retry, { nav.popBackStack() }, cast.onButton),
            )
        }

        composable<Route.Detail> { entry -> DetailRoute(entry.toRoute<Route.Detail>().itemId, nav, cast, ::play) }
        composable<Route.Person> { entry ->
            val r = entry.toRoute<Route.Person>()
            val vm = ftViewModel(key = r.personId) { personViewModel(r.personId) }
            val s by vm.state.collectAsStateWithLifecycle()
            PersonContent(s, r.name, r.image, PersonActions(onBack = { nav.popBackStack() }, onOpen = { openDetail(it.id) }, onRetry = vm::retry))
        }

        composable<Route.Player> { entry ->
            val r = entry.toRoute<Route.Player>()
            PlayerScreen(
                r.itemId, r.sourceId, r.startPositionMs, cast.state,
                onExit = { nav.popBackStack() },
                onReplace = { id, source, start ->
                    nav.navigate(Route.Player(id, source, start)) { popUpTo<Route.Player> { inclusive = true } }
                },
                onCastHandoff = { id, pos ->
                    cast.controller?.castItem(id, pos)
                    nav.navigate(CastControlRoute) { popUpTo<Route.Player> { inclusive = true } }
                },
                onCastButton = cast.onButton,
            )
        }

        composable<CastControlRoute> {
            val s by (cast.controller?.playback ?: MutableStateFlow(CastPlaybackState())).collectAsStateWithLifecycle()
            val c = cast.controller
            LaunchedEffect(s.phase, s.itemId) {
                // Nothing being cast anymore (stopped elsewhere / session ended) → leave.
                if (!s.active) nav.popBackStack()
            }
            CastControlContent(
                s,
                CastControlActions(
                    onCollapse = { nav.popBackStack() },
                    onTogglePlay = { c?.togglePlayPause() },
                    onSeekBy = { c?.seekBy(it) },
                    onSeekTo = { c?.seekTo(it) },
                    onPlayOnPhone = {
                        c?.handOffToLocal()?.let { h ->
                            nav.navigate(Route.Player(h.itemId, startPositionMs = h.positionMs)) { popUpTo<CastControlRoute> { inclusive = true } }
                        }
                    },
                    onStop = { c?.stopCasting() },
                    onRetry = { c?.retry() },
                    onRequest = { c?.request() },
                ),
            )
        }

        composable<Route.Requests> {
            val vm = ftViewModel { requestsViewModel() }
            val s by vm.state.collectAsStateWithLifecycle()
            val titles = rememberTitles(s.jobs.map { it.itemId })
            RequestsContent(
                s, titles, cast.state,
                RequestsActions(onOpen = { openDetail(it) }, onRefresh = vm::refresh, onCast = cast.onButton, onSearch = { nav.navigateTab(Route.Search) }),
            )
        }

        composable<Route.Settings> {
            val vm = ftViewModel { settingsViewModel() }
            val s by vm.state.collectAsStateWithLifecycle()
            val snackbar = LocalSnackbar.current
            val uriHandler = LocalUriHandler.current
            LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.messageShown() } }
            DisposableEffect(vm) { vm.setVisible(true); onDispose { vm.setVisible(false) } }
            SettingsContent(
                s, cast.state,
                SettingsActions(
                    onLists = { nav.navigate(Route.Lists) },
                    onQuality = vm::setQuality, onAutoplay = vm::setAutoplayNext, onSubtitles = vm::setSubtitlesEnabled,
                    onAudioLanguage = vm::setPreferredAudioLanguage, onSubtitleLanguage = vm::setPreferredSubtitleLanguage,
                    onSubtitleAppearance = { nav.navigate(Route.SubtitleAppearance) },
                    onAutoDownloadSubtitles = vm::setAutoDownloadSubtitles,
                    onServer = { nav.navigate(Route.ServerAddress) },
                    onOpenLink = { url -> runCatching { uriHandler.openUri(url) } }, onLicence = { nav.navigate(Route.Licence) }, onApproveTv = { nav.navigate(Route.ApproveDevice()) },
                    onRevokeSession = vm::revokeSession, onCheckUpdate = vm::checkForUpdate,
                    onInstallUpdate = vm::installUpdate,
                    onDownloads = { nav.navigate(Route.Downloads) },
                    onInvite = vm::createInvite, onDismissInvite = vm::dismissInvite,
                    onDownloadHeight = vm::setDownloadMaxHeight, onDownloadSize = vm::setDownloadMaxSizeGb,
                    onDownloadWifiOnly = vm::setDownloadWifiOnly,
                    onDemoMode = vm::setDemoMode, onSignOut = { cast.controller?.stopCasting(); vm.signOut() }, onCast = cast.onButton,
                ),
            )
        }

        composable<Route.Lists> {
            val vm = ftViewModel { listsViewModel() }
            val s by vm.state.collectAsStateWithLifecycle()
            val snackbar = LocalSnackbar.current
            LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.messageShown() } }
            ListsContent(
                s,
                ListsActions(
                    onBack = { nav.popBackStack() }, onQuery = vm::onQuery, onAdd = vm::add, onAddLink = vm::addLink, onRemove = vm::remove,
                    onMove = vm::move, onRetry = vm::retry, onRetrySearch = vm::retrySearch, onVoice = rememberVoiceSearch("Search lists", vm::onQuery),
                ),
            )
        }

        composable<Route.Licence> { LicenceContent(rememberLicence(), onBack = { nav.popBackStack() }) }
        composable<Route.ServerAddress> { ServerRoute(signedIn = true, onDone = { nav.popBackStack() }) }

        composable<Route.SubtitleAppearance> {
            val vm = ftViewModel { settingsViewModel() }
            val s by vm.state.collectAsStateWithLifecycle()
            SubtitleAppearanceContent(s.settings.subtitleStyle, vm::setSubtitleStyle, onBack = { nav.popBackStack() })
        }

        composable<Route.ApproveDevice> { entry ->
            val r = entry.toRoute<Route.ApproveDevice>()
            val vm = ftViewModel(key = "approve:${r.userCode}") { approveDeviceViewModel(r.userCode) }
            val s by vm.state.collectAsStateWithLifecycle()
            ApproveDeviceContent(s, vm::onCode, vm::approve, onBack = { nav.popBackStack() }, onDone = { nav.popBackStack() })
        }
    }
}

/** Titles for request rows (jobs only carry item ids). Cached per screen. */
@Composable
private fun rememberTitles(ids: List<String>): Map<String, CardFields> {
    val repo = LocalAppContainer.current.data.catalogRepository
    val cache = remember { mutableMapOf<String, CardFields>() }
    val unique = ids.distinct()
    val state = produceState<Map<String, CardFields>>(cache.toMap(), unique) {
        for (id in unique) {
            if (id in cache) continue
            runCatching { repo.item(id) }.onSuccess { cache[id] = it; value = cache.toMap() }
        }
    }
    return state.value
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailRoute(itemId: String, nav: NavHostController, cast: CastUi, play: (String, Long?, String?) -> Unit) {
    val vm = ftViewModel(key = itemId) { detailViewModel(itemId) }
    val s by vm.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    var versionsOf by rememberSaveable { mutableStateOf<String?>(null) } // the movie or episode whose versions are open
    var openReview by rememberSaveable { mutableStateOf<Int?>(null) }
    var downloadFor by rememberSaveable { mutableStateOf<String?>(null) }
    val downloadsVm = ftViewModel { downloadsViewModel() }
    val downloads by downloadsVm.byItem.collectAsStateWithLifecycle()
    LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.messageShown() } }
    val playId = s.playAction?.itemId ?: itemId
    DetailContent(
        s, cast.state,
        DetailActions(
            onBack = { nav.popBackStack() },
            onPlay = { id, start -> play(id, start, null) },
            onVersions = { versionsOf = playId },
            onEpisodeVersions = { versionsOf = it },
            onWatchlist = vm::toggleWatchlist, onFollow = vm::toggleFollow, onWatched = vm::toggleWatched,
            onEpisodeWatched = vm::setWatched, onSeason = vm::selectSeason, onRequest = vm::request,
            onOpen = { nav.navigate(Route.Detail(it.id)) },
            onPerson = { p -> p.id?.let { nav.navigate(Route.Person(it, p.name, p.image)) } },
            onCastButton = cast.onButton,
            onCastItem = { cast.castItem(playId, null) },
            onRetry = vm::retry,
            onReview = { openReview = it },
            onDownload = { downloadFor = it },
        ),
        downloads = downloads,
    )
    downloadFor?.let { id ->
        val ivm = ftViewModel(key = "download:$id") { itemDownloadViewModel(id) }
        val ds by ivm.state.collectAsStateWithLifecycle()
        LaunchedEffect(ds.message) { ds.message?.let { snackbar.showSnackbar(it); ivm.messageShown() } }
        val episode = s.currentSeason?.episodes?.firstOrNull { it.id == id }
        val title = episode?.let { "${it.number}. ${it.title}" } ?: s.item?.title ?: "Download"
        ModalBottomSheet(onDismissRequest = { downloadFor = null }, containerColor = FtColors.Surface) {
            DownloadSheetContent(
                title, ds,
                DownloadSheetActions(
                    onStart = ivm::start, onLimits = ivm::setLimits, onShowVersions = ivm::loadVersions, onHideVersions = ivm::hideVersions,
                    onDelete = { ivm.delete(); downloadFor = null },
                    onPlay = { downloadFor = null; nav.navigate(Route.Player(id)) },
                ),
            )
        }
    }
    val review = openReview?.let { i -> s.item?.reviews?.getOrNull(i) }
    if (review != null) {
        ModalBottomSheet(onDismissRequest = { openReview = null }, containerColor = FtColors.Surface) {
            ReviewSheetContent(review, s.item?.title.orEmpty())
        }
    }
    versionsOf?.let { id ->
        val svm = ftViewModel(key = "sources:$id") { sourcesViewModel(id) }
        val sources by svm.state.collectAsStateWithLifecycle()
        ModalBottomSheet(onDismissRequest = { versionsOf = null }, containerColor = FtColors.Surface) {
            VersionsSheetContent(sources, onPick = { versionsOf = null; play(id, null, it.sourceId) }, onRetry = svm::retry)
        }
    }
}
