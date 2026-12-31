package app.ftbtv.core.player

import app.ftbtv.core.data.DataModule
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.model.Quality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Desktop player wiring (replaces android/core/player/PlayerModule.kt; same public surface for the shared ViewModel
 * factories). The engine and the device profile are injected by `:app`: [engineFactory] builds the libmpv engine,
 * [detectProfile] runs the desktop capability detector. Defaults (no video, [fallbackProfile]) keep everything
 * compiling and testable without :mpv.
 */
class PlayerModule(
    private val data: DataModule,
    private val appScope: CoroutineScope,
    private val engineFactory: () -> PlayerEngine = { NoOpPlayerEngine() },
    private val detectProfile: suspend () -> DeviceProfile = { fallbackProfile() },
) {
    private val lock = Mutex()
    @Volatile private var cached: DeviceProfile? = null

    /** The detected profile with the user's quality setting applied. Detection runs once, off the main thread. */
    suspend fun deviceProfile(): DeviceProfile {
        val base = cached ?: lock.withLock {
            cached ?: withContext(Dispatchers.Default) { detectProfile() }.also { cached = it }
        }
        val quality: Quality = data.settingsStore.current.quality ?: DeviceProfileMapper.defaultQuality(base.formFactor)
        return base.copy(quality = quality)
    }

    fun createEngine(): PlayerEngine = engineFactory()

    /** One controller per player screen; [scope] should be the screen's (Main) scope, e.g. viewModelScope. */
    fun createController(scope: CoroutineScope, engine: PlayerEngine = createEngine()): PlaybackController =
        PlaybackController(
            repo = data.playbackRepository,
            engine = engine,
            deviceProfile = ::deviceProfile,
            scope = scope,
            settings = { data.settingsStore.current },
            trackMemory = data.trackMemory,
            backgroundScope = appScope,
            downloads = null, // no offline downloads on desktop v1
        )

    /** Present for the shared factories; downloads are unavailable on desktop (DownloadRepository refuses). */
    val downloader: Downloader by lazy {
        Downloader(data.playbackRepository, data.downloadRepository, ::deviceProfile) { data.settingsStore.current }
    }

    companion object {
        /**
         * A conservative PC profile used when no detector is wired in: libmpv decodes every contract codec in
         * software or hardware, but HDR output and audio passthrough are left off; resolution from the main screen.
         */
        fun fallbackProfile(): DeviceProfile {
            val (w, h) = runCatching {
                val mode = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.displayMode
                maxOf(mode.width, mode.height) to minOf(mode.width, mode.height)
            }.getOrNull()?.takeIf { it.first > 0 } ?: (1920 to 1080)
            return DeviceProfile(
                model = System.getProperty("os.name") ?: "PC",
                formFactor = FormFactor.Tv,
                maxWidth = w,
                maxHeight = h,
                videoCodecs = listOf("h264", "hevc", "av1", "vp9", "mpeg2"),
                audioDecode = listOf("aac", "ac3", "eac3", "dts", "dtshd", "truehd", "flac", "opus", "mp3"),
                containers = DeviceProfileMapper.CONTAINERS,
                quality = Quality.Best,
            )
        }
    }
}
