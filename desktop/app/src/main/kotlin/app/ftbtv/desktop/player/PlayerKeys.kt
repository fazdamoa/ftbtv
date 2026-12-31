package app.ftbtv.desktop.player

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/** What a key does in the player (overlay mode). */
enum class PlayerCommand {
    TogglePlay, SeekBack, SeekForward, VolumeUp, VolumeDown, ToggleFullscreen,

    /** Esc: close an open menu, else leave fullscreen, else leave the player. */
    Escape,
    ToggleMute, Next, CycleSubtitles, CycleAudio, SubtitleDelayEarlier, SubtitleDelayLater,
}

/**
 * Player keyboard map (overlay mode; in mpv-controls mode mpv's own bindings apply, see :mpv MpvKeys).
 *
 * | Key | Action |
 * |---|---|
 * | Space, K | play / pause |
 * | ←, J / →, L | −10 s / +10 s |
 * | ↑ / ↓ | volume ±5 |
 * | F, F11, Alt+Enter | fullscreen (double-click too) |
 * | Esc | close menu → leave fullscreen → back |
 * | M | mute | N | next episode | S | cycle subtitles (incl. off) | A | cycle audio |
 * | [ / ] | subtitle delay −/+ 100 ms (earlier/later) |
 */
object PlayerKeys {
    const val SEEK_STEP_MS = 10_000L
    const val VOLUME_STEP = 5

    fun commandFor(key: Key, ctrl: Boolean = false, alt: Boolean = false): PlayerCommand? {
        if (ctrl) return null // leave Ctrl+… to the app (e.g. Ctrl+F) and the OS
        if (alt) return if (key == Key.Enter) PlayerCommand.ToggleFullscreen else null
        return when (key) {
            Key.Spacebar, Key.K, Key.MediaPlayPause -> PlayerCommand.TogglePlay
            Key.DirectionLeft, Key.J, Key.MediaRewind -> PlayerCommand.SeekBack
            Key.DirectionRight, Key.L, Key.MediaFastForward -> PlayerCommand.SeekForward
            Key.DirectionUp -> PlayerCommand.VolumeUp
            Key.DirectionDown -> PlayerCommand.VolumeDown
            Key.F, Key.F11 -> PlayerCommand.ToggleFullscreen
            Key.Escape -> PlayerCommand.Escape
            Key.M -> PlayerCommand.ToggleMute
            Key.N, Key.MediaNext -> PlayerCommand.Next
            Key.S -> PlayerCommand.CycleSubtitles
            Key.A -> PlayerCommand.CycleAudio
            Key.LeftBracket -> PlayerCommand.SubtitleDelayEarlier
            Key.RightBracket -> PlayerCommand.SubtitleDelayLater
            else -> null
        }
    }

    fun commandFor(e: KeyEvent): PlayerCommand? =
        if (e.type != KeyEventType.KeyDown) null else commandFor(e.key, ctrl = e.isCtrlPressed || e.isMetaPressed, alt = e.isAltPressed)
}
