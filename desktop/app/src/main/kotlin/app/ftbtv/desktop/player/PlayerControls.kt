package app.ftbtv.desktop.player

import androidx.compose.runtime.Immutable
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.SubtitleResult
import app.ftbtv.core.player.PlaybackController
import app.ftbtv.core.ui.vm.PlayerUiState
import app.ftbtv.desktop.mpv.MpvEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

@Immutable
data class VolumeUi(val volume: Int = 100, val muted: Boolean = false)

/**
 * Engine controls the shared PlayerViewModel doesn't have (volume, mute, live subtitle restyle). [MpvExtras] drives
 * MpvEngine; [LocalExtras] keeps them in memory (tests, NoOp engine).
 */
interface PlayerExtras {
    val volume: Flow<VolumeUi>
    val currentVolume: VolumeUi
    fun setVolume(percent: Int)
    fun setMuted(muted: Boolean)
    fun applySubtitleStyle(style: SubtitleStyle)

    companion object {
        fun of(player: Any?, onVolumeChanged: (Int) -> Unit = {}): PlayerExtras =
            (player as? MpvEngine)?.let { MpvExtras(it, onVolumeChanged) } ?: LocalExtras(onVolumeChanged = onVolumeChanged)
    }
}

class MpvExtras(private val engine: MpvEngine, private val onVolumeChanged: (Int) -> Unit) : PlayerExtras {
    override val volume: Flow<VolumeUi> = engine.volume.map { VolumeUi(it.volume, it.muted) }
    override val currentVolume: VolumeUi get() = engine.volume.value.let { VolumeUi(it.volume, it.muted) }
    override fun setVolume(percent: Int) {
        val v = percent.coerceIn(0, 100)
        engine.setVolume(v)
        if (engine.volume.value.muted && v > 0) engine.setMuted(false)
        onVolumeChanged(v)
    }
    override fun setMuted(muted: Boolean) = engine.setMuted(muted)
    override fun applySubtitleStyle(style: SubtitleStyle) = engine.applySubtitleStyle(style)
}

class LocalExtras(initial: VolumeUi = VolumeUi(), private val onVolumeChanged: (Int) -> Unit = {}) : PlayerExtras {
    private val state = MutableStateFlow(initial)
    var lastStyle: SubtitleStyle? = null
        private set
    override val volume: Flow<VolumeUi> = state
    override val currentVolume: VolumeUi get() = state.value
    override fun setVolume(percent: Int) {
        val v = percent.coerceIn(0, 100)
        state.value = VolumeUi(v, muted = state.value.muted && v == 0)
        onVolumeChanged(v)
    }
    override fun setMuted(muted: Boolean) { state.value = state.value.copy(muted = muted) }
    override fun applySubtitleStyle(style: SubtitleStyle) { lastStyle = style }
}

/** Which panel of the overlay is open. */
enum class PlayerMenu { Audio, Subtitles, Online, Appearance }

/** Overlay-local UI state (not in the ViewModel). */
@Immutable
data class PlayerChrome(
    val controlsVisible: Boolean = true,
    val fullscreen: Boolean = false,
    val volume: VolumeUi = VolumeUi(),
    val menu: PlayerMenu? = null,
    /** The video has shown a frame for this playback (until then the backdrop covers the black video window). */
    val started: Boolean = true,
    /** Pins the seek bar's hover tooltip at this fraction (screenshots). */
    val seekPreview: Float? = null,
)

/** Every overlay callback (one object so screenshots/tests can pass [PlayerActions.None]). */
data class PlayerActions(
    val onBack: () -> Unit = {},
    val onTogglePlay: () -> Unit = {},
    val onSeekTo: (Long) -> Unit = {},
    val onSeekBy: (Long) -> Unit = {},
    val onNext: () -> Unit = {},
    val onVolume: (Int) -> Unit = {},
    val onMute: (Boolean) -> Unit = {},
    val onSelectAudio: (String) -> Unit = {},
    val onSelectSubtitle: (String?) -> Unit = {},
    val onSearchOnline: (String?) -> Unit = {},
    val onPickOnline: (SubtitleResult) -> Unit = {},
    val onSubtitleDelay: (Long) -> Unit = {},
    val onResetSubtitleDelay: () -> Unit = {},
    val onSubtitleStyle: (SubtitleStyle) -> Unit = {},
    val onFullscreen: (Boolean) -> Unit = {},
    val onMenu: (PlayerMenu?) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRequest: () -> Unit = {},
    val onDismissUpNext: () -> Unit = {},
    val onStartOver: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
    /** Any interaction: keep the controls visible. */
    val onActivity: () -> Unit = {},
) {
    companion object {
        val None = PlayerActions()
    }
}

object PlayerSteps {
    const val BACK_MS = 10_000L
    const val FORWARD_BUTTON_MS = 30_000L
}

/** Runs a keyboard [PlayerCommand] against the current state (pure: everything goes through [actions]). */
fun PlayerCommand.run(state: PlayerUiState, chrome: PlayerChrome, actions: PlayerActions) {
    when (this) {
        PlayerCommand.TogglePlay -> actions.onTogglePlay()
        PlayerCommand.SeekBack -> actions.onSeekBy(-PlayerKeys.SEEK_STEP_MS)
        PlayerCommand.SeekForward -> actions.onSeekBy(PlayerKeys.SEEK_STEP_MS)
        PlayerCommand.VolumeUp -> actions.onVolume((chrome.volume.volume + PlayerKeys.VOLUME_STEP).coerceAtMost(100))
        PlayerCommand.VolumeDown -> actions.onVolume((chrome.volume.volume - PlayerKeys.VOLUME_STEP).coerceAtLeast(0))
        PlayerCommand.ToggleFullscreen -> actions.onFullscreen(!chrome.fullscreen)
        PlayerCommand.Escape -> when {
            chrome.menu != null -> actions.onMenu(null)
            chrome.fullscreen -> actions.onFullscreen(false)
            else -> actions.onBack()
        }
        PlayerCommand.ToggleMute -> actions.onMute(!chrome.volume.muted)
        PlayerCommand.Next -> if (state.playback.playback?.next != null) actions.onNext()
        PlayerCommand.CycleSubtitles -> {
            val ids = listOf<String?>(null) + state.tracks.subtitles.filter { it.supported }.map { it.id }
            val current = state.tracks.subtitles.firstOrNull { it.selected }?.id
            actions.onSelectSubtitle(ids[(ids.indexOf(current) + 1) % ids.size])
        }
        PlayerCommand.CycleAudio -> {
            val ids = state.tracks.audio.filter { it.supported }.map { it.id }
            if (ids.size > 1) {
                val current = state.tracks.audio.firstOrNull { it.selected }?.id
                actions.onSelectAudio(ids[(ids.indexOf(current) + 1) % ids.size])
            }
        }
        PlayerCommand.SubtitleDelayEarlier -> actions.onSubtitleDelay(-PlaybackController.SUBTITLE_DELAY_STEP_MS)
        PlayerCommand.SubtitleDelayLater -> actions.onSubtitleDelay(PlaybackController.SUBTITLE_DELAY_STEP_MS)
    }
}

/** Top-bar lines: episodes → ("Game of Thrones", "S1 · E3 · Lord Snow"); movies → (title, year). */
fun titleLines(card: Card?): Pair<String, String?> {
    card ?: return "" to null
    val isEpisode = card.kind == ItemKind.Episode || ItemIds.kindOf(card.id) == ItemKind.Episode
    if (!isEpisode) return card.title to (card.subtitle ?: card.year?.toString())
    val parts = card.subtitle?.split(" · ").orEmpty()
    val code = ItemIds.seasonEpisodeOf(card.id)?.let { (s, e) -> "S$s · E$e" }
        ?: parts.take(2).takeIf { it.size == 2 && it[0].startsWith("S") && it[1].startsWith("E") }?.joinToString(" · ")
    val show = if (parts.size >= 3) parts.drop(2).joinToString(" · ") else null
    return (show ?: card.title) to listOfNotNull(code, card.title.takeIf { show != null }).joinToString(" · ").ifBlank { null }
}
