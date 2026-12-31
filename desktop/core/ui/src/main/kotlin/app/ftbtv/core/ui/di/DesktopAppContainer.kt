package app.ftbtv.core.ui.di

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import app.ftbtv.core.ui.components.WebImagesOnly
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.data.DataModule
import app.ftbtv.core.data.DesktopPaths
import app.ftbtv.core.data.repo.DeviceIdentity
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.player.CastController
import app.ftbtv.core.player.NoOpPlayerEngine
import app.ftbtv.core.player.PlayerEngine
import app.ftbtv.core.player.PlayerModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.swing.Swing
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * Manual DI for the desktop app (replaces android/core/ui/.../di/AppContainer.kt). One instance, created
 * in `main()`. It has the same members the shared factories in ViewModelFactories.kt use (`data`, `player`,
 * `buildInfo`, `formFactor`), so `ftViewModel { homeViewModel() }` works exactly as on Android.
 *
 * [engineFactory] builds the video engine for each player screen (`:mpv`'s `MpvEngine`); [detectProfile] detects
 * the PC's DeviceProfile once. The defaults play nothing / use [PlayerModule.fallbackProfile].
 */
class AppContainer(
    val buildInfo: BuildInfo,
    engineFactory: () -> PlayerEngine = { NoOpPlayerEngine() },
    detectProfile: suspend () -> DeviceProfile = { PlayerModule.fallbackProfile() },
    val dataDir: File = DesktopPaths.dataDir,
    val cacheDir: File = DesktopPaths.cacheDir,
    windows: Boolean = DesktopPaths.isWindows,
    /** Main-thread dispatcher; tests pass a test dispatcher. */
    mainDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Swing,
) {
    /** App-lifetime scope (progress `stop` reports, update downloads), on the Swing/Compose UI thread. */
    val appScope = CoroutineScope(SupervisorJob() + mainDispatcher)

    /**
     * Not a TV for the shared LoginViewModel's purposes: the password form comes first (the device-code flow stays
     * available). Desktop layout decisions belong in :app, not here.
     */
    val formFactor: FormFactor = FormFactor.Tablet

    val identity = DeviceIdentity(DesktopPaths.deviceName(), DeviceKind.Web)

    val data = DataModule(buildInfo, identity, appScope, dataDir = dataDir, cacheDir = cacheDir, windows = windows)
    val player = PlayerModule(data, appScope, engineFactory, detectProfile)

    /** No Cast sender on desktop. */
    var castController: CastController = CastController.NoOp

    /** Coil on the app's OkHttp pool (TMDB images load directly from image.tmdb.org); 256 MB disk cache. */
    fun newImageLoader(context: PlatformContext = PlatformContext.INSTANCE): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(WebImagesOnly) // image addresses come from the server: never open files with them
                add(OkHttpNetworkFetcherFactory(callFactory = { data.http.media }))
            }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            .diskCache { DiskCache.Builder().directory(File(cacheDir, "images").toOkioPath()).maxSizeBytes(256L * 1024 * 1024).build() }
            .crossfade(true)
            .build()
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided; wrap content in ProvideAppContainer(container) { … }") }

/**
 * Root of the desktop UI: provides [container] and a window-level ViewModelStore (Compose Desktop has no Activity;
 * NavHost destinations get their own per-entry stores). ViewModels created outside the NavHost (e.g. AppViewModel)
 * live until the window closes.
 */
@Composable
fun ProvideAppContainer(container: AppContainer, content: @Composable () -> Unit) {
    val owner = remember {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalAppContainer provides container, LocalViewModelStoreOwner provides owner, content = content)
}

/**
 * `val vm = ftViewModel(key = itemId) { detailViewModel(itemId) }`. Scoped to the current NavBackStackEntry (or the
 * window, see [ProvideAppContainer]). Use [key] when the same screen type can be on the back stack with different
 * arguments.
 */
@Composable
inline fun <reified VM : ViewModel> ftViewModel(key: String? = null, crossinline create: AppContainer.() -> VM): VM {
    val container = LocalAppContainer.current
    return viewModel(key = key, factory = viewModelFactory { initializer { container.create() } })
}
