package app.ftbtv.desktop

import app.ftbtv.core.data.DataModule
import app.ftbtv.core.data.settings.SettingsStore
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.player.PlayerEngine
import app.ftbtv.desktop.mpv.MpvPlayer
import app.ftbtv.desktop.mpv.MpvEngine
import app.ftbtv.desktop.mpv.MpvSettings
import app.ftbtv.desktop.mpv.OkHttpStreamProber
import app.ftbtv.desktop.mpv.binding.LibMpvLoader
import app.ftbtv.desktop.window.DesktopPrefs

/**
 * The one place the video engine is chosen: the libmpv [MpvEngine] (libmpv from `-Dftbtv.mpvDir`, which `main()`
 * defaults to `DesktopPaths.mpvDir`) and the desktop profile detector (`MpvPlayer.profileDetector`). Each player screen gets a fresh
 * engine via the shared `playerViewModel()` factory.
 *
 * Like `MpvPlayer.engineFactory`, plus the last volume. Settings honoured: audio passthrough (mpv `audio-spdif` + the profile's `audioPassthrough`), subtitle style, the
 * desktop-only "Use mpv's built-in controls" and last volume ([DesktopPrefs]). Preferred audio/subtitle languages and
 * "subtitles on" reach mpv per file through the controller's `LoadRequest.tracks`; quality is applied per call by
 * `PlayerModule.deviceProfile()`.
 */
object PlayerWiring {

    /** Null if libmpv loads; otherwise a user-readable reason (shown by the player instead of a black window). */
    fun unavailableReason(): String? {
        if (LibMpvLoader.isAvailable()) return null
        val detail = runCatching { LibMpvLoader.load() }.exceptionOrNull()?.let { it.cause?.message ?: it.message }
        return detail ?: "libmpv could not be loaded"
    }

    fun createEngine(data: DataModule, prefs: DesktopPrefs): PlayerEngine {
        val p = prefs.current
        val settings = MpvSettings.from(data.settingsStore.current, data.buildInfo.versionName, builtInControls = p.useMpvControls)
            .copy(volume = p.volume)
        val prober = OkHttpStreamProber(data.http.media, userAgent = data.buildInfo.userAgent)
        val engine = MpvEngine(settings = settings, prober = prober)
        if (settings.builtInControls && engine.isAvailable && !engine.oscAvailable) {
            // This libmpv has no Lua, so no OSC: mpv's "built-in controls" would be no controls at all. Use the overlay.
            engine.release()
            return MpvEngine(settings = settings.copy(builtInControls = false), prober = prober)
        }
        return engine
    }

    /** Runs once per app start (PlayerModule caches it), off the main thread. */
    suspend fun detectProfile(settings: SettingsStore): DeviceProfile = MpvPlayer.profileDetector { settings.current }()
}
