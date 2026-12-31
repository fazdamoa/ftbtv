package app.ftbtv.core.player

import android.content.Context
import app.ftbtv.core.data.DataModule
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Quality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Player wiring: device profile (detected once, cached) and factories for engines/controllers. */
class PlayerModule(
    context: Context,
    private val data: DataModule,
    private val appScope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val detector = DeviceProfileDetector(appContext)
    private val lock = Mutex()
    @Volatile private var cached: DeviceProfile? = null

    /** The detected profile with the user's quality setting applied. Detection runs once, off the main thread. */
    suspend fun deviceProfile(): DeviceProfile {
        val base = cached ?: lock.withLock {
            cached ?: withContext(Dispatchers.Default) { detector.detect(null) }.also { cached = it }
        }
        val quality: Quality = data.settingsStore.current.quality ?: DeviceProfileMapper.defaultQuality(base.formFactor)
        return base.copy(quality = quality)
    }

    fun createEngine(): PlayerEngine {
        val s = data.settingsStore.current
        return ExoPlayerEngine(
            appContext, data.http.media, PlayerOptions(audioPassthrough = s.audioPassthrough, tunneling = s.tunneling),
            localRoot = { data.downloadRepository.root },
        )
    }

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
            downloads = data.downloadRepository,
            allowDataSubtitles = { data.isDemo },
        )

    val downloader: Downloader by lazy {
        Downloader(data.playbackRepository, data.downloadRepository, ::deviceProfile) { data.settingsStore.current }
    }
}
