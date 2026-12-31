package app.ftbtv.core.data

import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.data.api.RetrofitFtbtvApi
import app.ftbtv.core.data.api.SwitchableFtbtvApi
import app.ftbtv.core.data.auth.AuthInterceptor
import app.ftbtv.core.data.auth.DesktopTokenStore
import app.ftbtv.core.data.auth.HttpTokenRefresher
import app.ftbtv.core.data.auth.TokenAuthenticator
import app.ftbtv.core.data.auth.TokenProtector
import app.ftbtv.core.data.auth.TokenStore
import app.ftbtv.core.data.downloads.DownloadRepository
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.net.AddressResult
import app.ftbtv.core.data.net.HttpClients
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.data.net.UpdatePlatformInterceptor
import app.ftbtv.core.data.repo.AppRepository
import app.ftbtv.core.data.repo.AuthRepository
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.data.repo.DataChanges
import app.ftbtv.core.data.repo.DeviceIdentity
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.data.repo.SubtitleRepository
import app.ftbtv.core.data.settings.JsonSettingsStore
import app.ftbtv.core.data.settings.JsonTrackMemory
import app.ftbtv.core.data.settings.SettingsStore
import app.ftbtv.core.data.settings.TrackMemory
import app.ftbtv.core.data.update.AppUpdater
import app.ftbtv.core.data.update.WindowsInstallerLauncher
import app.ftbtv.core.data.update.WindowsUpdateVerifier
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import java.io.File

/**
 * Static facts about the running build (desktop replacement of the class in android/core/data/DataModule.kt).
 * [debug] = dev build: demo mode and HTTP logging, like Android's BuildConfig.DEBUG.
 */
data class BuildInfo(
    val applicationId: String,
    val versionCode: Int,
    val versionName: String,
    val debug: Boolean,
    /** Server address baked in at build time (`ftbtv.serverUrl`); empty = ask on first start. */
    val serverUrl: String = "",
    /** The project's web page (`ftbtv.repoUrl`), for the source and releases links; empty = no links. See [ProjectLinks]. */
    val repoUrl: String = "",
    /** Public key that updates must be signed with (`ftbtv.updateKey`); empty = this build never installs updates. */
    val updateKey: String = "",
) {
    /** [serverUrl] normalised; empty if none was baked in or it isn't a usable address. */
    val defaultServerUrl: String get() = (ServerAddress.parse(serverUrl) as? AddressResult.Valid)?.url.orEmpty()

    val userAgent: String get() = "ftbtv-windows/$versionName"

    companion object {
        const val PLATFORM = "windows"
    }
}

/**
 * Wires the desktop data layer: same public surface as Android's DataModule (the shared ViewModel factories use it),
 * with JSON-file stores in [dataDir], DPAPI-protected tokens on Windows and the Windows installer for updates.
 */
class DataModule(
    val buildInfo: BuildInfo,
    identity: DeviceIdentity,
    appScope: CoroutineScope,
    dataDir: File = DesktopPaths.dataDir,
    cacheDir: File = DesktopPaths.cacheDir,
    windows: Boolean = DesktopPaths.isWindows,
    tokenProtector: TokenProtector = TokenProtector.default(windows),
) {
    val settingsStore: SettingsStore = JsonSettingsStore(
        File(dataDir, "settings.json"), JsonSettingsStore.DESKTOP_DEFAULTS.copy(serverUrl = buildInfo.defaultServerUrl),
    )
    val trackMemory: TrackMemory = JsonTrackMemory(File(dataDir, "track_choices.json"))
    val tokenStore: TokenStore = DesktopTokenStore(File(dataDir, "tokens.json"), tokenProtector)

    /** Demo mode is only honoured in dev builds. */
    val isDemo: Boolean get() = buildInfo.debug && settingsStore.current.demoMode

    val http: HttpClients by lazy {
        lateinit var clients: HttpClients
        clients = HttpClients(
            baseUrl = { settingsStore.current.serverUrl },
            userAgent = buildInfo.userAgent,
            debugLogging = buildInfo.debug,
            authInterceptorFactory = { AuthInterceptor(tokenStore) },
            authenticatorFactory = { TokenAuthenticator(tokenStore, HttpTokenRefresher(clients.bare)) },
        )
        clients
    }

    /** [HttpClients.api] plus `platform=windows` on the update check. */
    val apiClient: OkHttpClient by lazy {
        http.api.newBuilder().addInterceptor(UpdatePlatformInterceptor(BuildInfo.PLATFORM)).build()
    }

    val fakeApi: FakeFtbtvApi by lazy { FakeFtbtvApi() }
    val api: FtbtvApi by lazy { SwitchableFtbtvApi(RetrofitFtbtvApi(apiClient), fakeApi) { isDemo } }

    val changes = DataChanges()
    val authRepository by lazy { AuthRepository(api, tokenStore, identity) }
    val catalogRepository by lazy { CatalogRepository(api, changes) }
    val playbackRepository by lazy { PlaybackRepository(api, changes) }
    val appRepository by lazy { AppRepository(api) }

    /** No offline downloads in the desktop app: an always-empty stand-in. */
    val downloadRepository by lazy { DownloadRepository() }

    /**
     * Called after the update installer started (it installs silently and relaunches ftbtv). `:app` sets this to close
     * the window and exit; the default exits the JVM.
     */
    @Volatile
    var onUpdateInstallerStarted: () -> Unit = { Runtime.getRuntime().exit(0) }

    val updateVerifier = WindowsUpdateVerifier(buildInfo.updateKey, buildInfo.versionCode)
    val appUpdater by lazy {
        AppUpdater(
            File(cacheDir, "updates"), http.media, appScope,
            launcher = WindowsInstallerLauncher(windows, updateVerifier::isStillVerified, onLaunched = { onUpdateInstallerStarted() }),
            verifier = updateVerifier,
            fileName = { "ftbtv-setup-${it.versionCode}.exe" },
        )
    }
    val subtitleRepository by lazy { SubtitleRepository(api) { settingsStore.current.serverUrl + "|" + isDemo } }
}
