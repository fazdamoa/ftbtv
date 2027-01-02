package app.ftbtv.core.ui.di

import app.ftbtv.core.data.net.ServerChecker
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.PlayPurpose
import app.ftbtv.core.ui.vm.AppViewModel
import app.ftbtv.core.ui.vm.ApproveDeviceViewModel
import app.ftbtv.core.ui.vm.BrowseViewModel
import app.ftbtv.core.ui.vm.DetailViewModel
import app.ftbtv.core.ui.vm.DownloadsViewModel
import app.ftbtv.core.ui.vm.ItemDownloadViewModel
import app.ftbtv.core.ui.vm.HomeViewModel
import app.ftbtv.core.ui.vm.LibraryViewModel
import app.ftbtv.core.ui.vm.ListsViewModel
import app.ftbtv.core.ui.vm.LoginViewModel
import app.ftbtv.core.ui.vm.PersonViewModel
import app.ftbtv.core.ui.vm.PlayerViewModel
import app.ftbtv.core.ui.vm.RequestsViewModel
import app.ftbtv.core.ui.vm.SearchViewModel
import app.ftbtv.core.ui.vm.ServerSetupViewModel
import app.ftbtv.core.ui.vm.SettingsViewModel
import app.ftbtv.core.ui.vm.SourcesViewModel

/*
 * One-liners for building the shared ViewModels from the container:
 *   val vm = ftViewModel { homeViewModel() }
 *   val vm = ftViewModel(key = route.itemId) { detailViewModel(route.itemId) }
 */

fun AppContainer.appViewModel() = AppViewModel(data.authRepository, data.settingsStore)

/** First-run server address, and "change server" from sign-in and Settings. */
fun AppContainer.serverSetupViewModel() = ServerSetupViewModel(
    data.settingsStore, data.authRepository, ServerChecker(data.http.probe)::check, onServerChanged = data.catalogRepository::clearCaches,
)
fun AppContainer.loginViewModel() = LoginViewModel(data.authRepository, data.settingsStore, formFactor, buildInfo.debug)
fun AppContainer.approveDeviceViewModel(code: String?) = ApproveDeviceViewModel(data.authRepository, code)
fun AppContainer.homeViewModel() = HomeViewModel(data.catalogRepository, data.changes)

/** My list (the tab that replaced Library): same rows UI and card actions as Home, from `GET /v1/mylist`. */
fun AppContainer.myListViewModel() = HomeViewModel(data.catalogRepository, data.changes, isHome = false) { data.catalogRepository.myList() }
fun AppContainer.browseViewModel(type: MediaType = MediaType.Movie, path: String? = null, title: String? = null) =
    BrowseViewModel(data.catalogRepository, type, path, title)
fun AppContainer.searchViewModel() = SearchViewModel(data.catalogRepository, settings = data.settingsStore)
fun AppContainer.libraryViewModel(type: MediaType? = null) = LibraryViewModel(data.catalogRepository, type)
/** [season]: select this season instead of the next-up episode's. */
fun AppContainer.detailViewModel(itemId: String, season: Int? = null) =
    DetailViewModel(itemId, data.catalogRepository, data.playbackRepository, data.changes, initialSeason = season)
fun AppContainer.listsViewModel() = ListsViewModel(data.catalogRepository)
fun AppContainer.personViewModel(personId: String) = PersonViewModel(personId, data.catalogRepository)
fun AppContainer.sourcesViewModel(itemId: String, purpose: PlayPurpose = PlayPurpose.Local) =
    SourcesViewModel(itemId, data.playbackRepository, player::deviceProfile, purpose)
fun AppContainer.playerViewModel(itemId: String, sourceId: String? = null, startPositionMs: Long? = null) =
    PlayerViewModel(itemId, sourceId, startPositionMs, { scope -> player.createController(scope) }, data.playbackRepository, data.settingsStore, data.subtitleRepository)
fun AppContainer.downloadsViewModel() = DownloadsViewModel(data.downloadRepository, player.downloader)
fun AppContainer.itemDownloadViewModel(itemId: String) =
    ItemDownloadViewModel(itemId, data.downloadRepository, player.downloader, data.settingsStore)
fun AppContainer.requestsViewModel() = RequestsViewModel(data.playbackRepository)
fun AppContainer.settingsViewModel() = SettingsViewModel(
    data.settingsStore, data.authRepository, data.appRepository, data.catalogRepository, buildInfo, player::deviceProfile,
    data.subtitleRepository, data.appUpdater,
)

/** `"movie"`/`"show"` route strings → [MediaType]. */
fun mediaTypeOf(wire: String?): MediaType? = MediaType.entries.firstOrNull { it.wire == wire }
