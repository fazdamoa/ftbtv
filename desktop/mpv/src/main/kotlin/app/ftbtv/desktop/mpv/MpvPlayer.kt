package app.ftbtv.desktop.mpv

import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.player.PlayerEngine
import okhttp3.OkHttpClient

/**
 * Wiring for `:app` (desktop `PlayerModule(data, appScope, engineFactory, detectProfile)`):
 * ```
 * PlayerModule(
 *     data, appScope,
 *     engineFactory = MpvPlayer.engineFactory(
 *         settings = { data.settingsStore.current }, appVersion = BuildInfo.versionName,
 *         builtInControls = { desktopSettings.useMpvControls }, http = data.http.media),
 *     detectProfile = MpvPlayer.profileDetector { data.settingsStore.current },
 * )
 * ```
 * The player screen then gets the engine back with `playerViewModel.player as? MpvEngine` and shows it in
 * [app.ftbtv.desktop.mpv.video.MpvVideoWindow].
 */
object MpvPlayer {
    /** True when libmpv can be loaded (e.g. to show a "player missing" message instead of a black window). */
    fun isAvailable(): Boolean = app.ftbtv.desktop.mpv.binding.LibMpvLoader.isAvailable()

    fun engineFactory(
        settings: () -> AppSettings,
        appVersion: String,
        builtInControls: () -> Boolean = { false },
        http: OkHttpClient = OkHttpClient(),
    ): () -> PlayerEngine = {
        val s = MpvSettings.from(settings(), appVersion, builtInControls())
        MpvEngine(settings = s, prober = OkHttpStreamProber(http, userAgent = "ftbtv-windows/$appVersion"))
    }

    /** For PlayerModule.detectProfile (runs once per app start, off the main thread). */
    fun profileDetector(settings: () -> AppSettings): suspend () -> DeviceProfile = {
        DesktopDeviceProfileDetector(audioPassthrough = { settings().audioPassthrough }).detect(settings().quality)
    }
}
