package app.ftbtv.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.data.api.RetrofitFtbtvApi
import app.ftbtv.core.data.api.SwitchableFtbtvApi
import app.ftbtv.core.data.auth.AuthInterceptor
import app.ftbtv.core.data.auth.DataStoreTokenStore
import app.ftbtv.core.data.auth.HttpTokenRefresher
import app.ftbtv.core.data.auth.KeystoreSecretCipher
import app.ftbtv.core.data.auth.TokenAuthenticator
import app.ftbtv.core.data.auth.TokenStore
import app.ftbtv.core.data.downloads.DownloadRepository
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.net.AddressResult
import app.ftbtv.core.data.net.HttpClients
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.data.repo.AppRepository
import app.ftbtv.core.data.repo.AuthRepository
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.data.repo.DataChanges
import app.ftbtv.core.data.repo.DeviceIdentity
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.data.repo.SubtitleRepository
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.DataStoreSettingsStore
import app.ftbtv.core.data.settings.SettingsStore
import app.ftbtv.core.data.settings.DataStoreTrackMemory
import app.ftbtv.core.data.settings.TrackMemory
import app.ftbtv.core.data.update.ApkUpdateVerifier
import app.ftbtv.core.data.update.AppUpdater
import app.ftbtv.core.data.update.SystemApkLauncher
import kotlinx.coroutines.CoroutineScope

private val Context.authDataStore: DataStore<Preferences> by preferencesDataStore(name = "auth")
private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")
private val Context.trackDataStore: DataStore<Preferences> by preferencesDataStore(name = "track_choices")

/** Static facts about the running build, provided by :app. */
data class BuildInfo(
    val applicationId: String,
    val versionCode: Int,
    val versionName: String,
    val debug: Boolean,
    /** Server address baked in at build time (`ftbtv.serverUrl`); empty = ask on first start. */
    val serverUrl: String = "",
    /** The project's web page (`ftbtv.repoUrl`), for the source and releases links; empty = no links. See [ProjectLinks]. */
    val repoUrl: String = "",
) {
    /** [serverUrl] normalised; empty if none was baked in or it isn't a usable address. */
    val defaultServerUrl: String get() = (ServerAddress.parse(serverUrl) as? AddressResult.Valid)?.url.orEmpty()

    val userAgent: String get() = "ftbtv-android/$versionName ($versionCode)"
}

/** Wires the data layer. Created once by the AppContainer. */
class DataModule(
    context: Context,
    val buildInfo: BuildInfo,
    identity: DeviceIdentity,
    appScope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    val settingsStore: SettingsStore = DataStoreSettingsStore(appContext.settingsDataStore, AppSettings(serverUrl = buildInfo.defaultServerUrl))
    val trackMemory: TrackMemory = DataStoreTrackMemory(appContext.trackDataStore)
    val tokenStore: TokenStore = DataStoreTokenStore(appContext.authDataStore, KeystoreSecretCipher(), appScope)

    /** Demo mode is only honoured in debug builds. */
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

    val fakeApi: FakeFtbtvApi by lazy { FakeFtbtvApi() }
    val api: FtbtvApi by lazy { SwitchableFtbtvApi(RetrofitFtbtvApi(http.api), fakeApi) { isDemo } }

    val changes = DataChanges()
    val authRepository by lazy { AuthRepository(api, tokenStore, identity) }
    val catalogRepository by lazy { CatalogRepository(api, changes) }
    val playbackRepository by lazy { PlaybackRepository(api, changes) }
    val appRepository by lazy { AppRepository(api) }
    val downloadRepository by lazy { DownloadRepository(appContext, buildInfo.userAgent) }
    val appUpdater by lazy {
        AppUpdater(SystemApkLauncher.updatesDir(appContext), http.media, appScope, SystemApkLauncher(appContext), ApkUpdateVerifier(appContext))
    }
    val subtitleRepository by lazy { SubtitleRepository(api) { settingsStore.current.serverUrl + "|" + isDemo } }
}
