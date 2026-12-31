package app.ftbtv.desktop.player

import androidx.compose.ui.input.key.Key
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.player.PlaybackController
import app.ftbtv.desktop.PlayerFixtures
import app.ftbtv.desktop.window.AppShortcut
import app.ftbtv.desktop.window.AppShortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerKeysTest {

    @Test fun keyboardMap() {
        val table = mapOf(
            Key.Spacebar to PlayerCommand.TogglePlay,
            Key.K to PlayerCommand.TogglePlay,
            Key.DirectionLeft to PlayerCommand.SeekBack,
            Key.J to PlayerCommand.SeekBack,
            Key.DirectionRight to PlayerCommand.SeekForward,
            Key.L to PlayerCommand.SeekForward,
            Key.DirectionUp to PlayerCommand.VolumeUp,
            Key.DirectionDown to PlayerCommand.VolumeDown,
            Key.F to PlayerCommand.ToggleFullscreen,
            Key.F11 to PlayerCommand.ToggleFullscreen,
            Key.Escape to PlayerCommand.Escape,
            Key.M to PlayerCommand.ToggleMute,
            Key.N to PlayerCommand.Next,
            Key.S to PlayerCommand.CycleSubtitles,
            Key.A to PlayerCommand.CycleAudio,
            Key.LeftBracket to PlayerCommand.SubtitleDelayEarlier,
            Key.RightBracket to PlayerCommand.SubtitleDelayLater,
        )
        table.forEach { (key, cmd) -> assertEquals("$key", cmd, PlayerKeys.commandFor(key)) }
        assertEquals(PlayerCommand.ToggleFullscreen, PlayerKeys.commandFor(Key.Enter, alt = true))
        assertNull(PlayerKeys.commandFor(Key.Enter))
        assertNull(PlayerKeys.commandFor(Key.F, ctrl = true)) // Ctrl+F is the app's Search
        assertNull(PlayerKeys.commandFor(Key.Q))
    }

    @Test fun appShortcuts() {
        assertEquals(AppShortcut.Search, AppShortcuts.shortcutFor(Key.F, ctrl = true))
        assertEquals(AppShortcut.Search, AppShortcuts.shortcutFor(Key.F, ctrl = false, meta = true))
        assertNull(AppShortcuts.shortcutFor(Key.F, ctrl = false))
        assertNull(AppShortcuts.shortcutFor(Key.F, ctrl = true, shift = true))
    }

    private class Recorder {
        val calls = mutableListOf<String>()
        val actions = PlayerActions(
            onBack = { calls += "back" },
            onTogglePlay = { calls += "toggle" },
            onSeekBy = { calls += "seekBy:$it" },
            onNext = { calls += "next" },
            onVolume = { calls += "volume:$it" },
            onMute = { calls += "mute:$it" },
            onSelectAudio = { calls += "audio:$it" },
            onSelectSubtitle = { calls += "sub:$it" },
            onSubtitleDelay = { calls += "delay:$it" },
            onFullscreen = { calls += "fullscreen:$it" },
            onMenu = { calls += "menu:$it" },
        )
    }

    @Test fun commandsDriveTheActions() {
        val r = Recorder()
        val state = PlayerFixtures.playing()
        val chrome = PlayerChrome(volume = VolumeUi(50, muted = false))
        listOf(
            PlayerCommand.TogglePlay, PlayerCommand.SeekBack, PlayerCommand.SeekForward, PlayerCommand.VolumeUp,
            PlayerCommand.VolumeDown, PlayerCommand.ToggleFullscreen, PlayerCommand.ToggleMute, PlayerCommand.Next,
            PlayerCommand.SubtitleDelayEarlier, PlayerCommand.SubtitleDelayLater,
        ).forEach { it.run(state, chrome, r.actions) }
        val step = PlaybackController.SUBTITLE_DELAY_STEP_MS
        assertEquals(
            listOf("toggle", "seekBy:-10000", "seekBy:10000", "volume:55", "volume:45", "fullscreen:true", "mute:true", "next", "delay:-$step", "delay:$step"),
            r.calls,
        )
    }

    @Test fun escape_closesMenu_thenLeavesFullscreen_thenGoesBack() {
        val r = Recorder()
        val state = PlayerFixtures.playing()
        PlayerCommand.Escape.run(state, PlayerChrome(menu = PlayerMenu.Audio, fullscreen = true), r.actions)
        PlayerCommand.Escape.run(state, PlayerChrome(fullscreen = true), r.actions)
        PlayerCommand.Escape.run(state, PlayerChrome(), r.actions)
        assertEquals(listOf("menu:null", "fullscreen:false", "back"), r.calls)
    }

    @Test fun cycling_subtitlesIncludeOff_audioWraps_volumeClamps() {
        val r = Recorder()
        val s = PlayerFixtures.playing() // English subtitle s:1 and audio a:1 selected
        PlayerCommand.CycleSubtitles.run(s, PlayerChrome(), r.actions)
        val lastSub = s.copy(tracks = s.tracks.copy(subtitles = s.tracks.subtitles.map { it.copy(selected = it.id == "s:4") }))
        PlayerCommand.CycleSubtitles.run(lastSub, PlayerChrome(), r.actions)
        PlayerCommand.CycleAudio.run(s, PlayerChrome(), r.actions)
        val lastAudio = s.copy(tracks = s.tracks.copy(audio = s.tracks.audio.map { it.copy(selected = it.id == "a:3") }))
        PlayerCommand.CycleAudio.run(lastAudio, PlayerChrome(), r.actions)
        PlayerCommand.VolumeUp.run(s, PlayerChrome(volume = VolumeUi(98)), r.actions)
        PlayerCommand.VolumeDown.run(s, PlayerChrome(volume = VolumeUi(3)), r.actions)
        assertEquals(listOf("sub:s:2", "sub:null", "audio:a:2", "audio:a:1", "volume:100", "volume:0"), r.calls)
    }

    @Test fun next_onlyWithANextEpisode() {
        val r = Recorder()
        PlayerCommand.Next.run(PlayerFixtures.playing(playback = PlayerFixtures.movie), PlayerChrome(), r.actions)
        assertEquals(emptyList<String>(), r.calls)
    }

    @Test fun titleLines_episodeAndMovie() {
        val ep = Card("s1399:1:3", ItemKind.Episode, "Lord Snow", "S1 · E3 · Game of Thrones")
        assertEquals("Game of Thrones" to "S1 · E3 · Lord Snow", titleLines(ep))
        assertEquals("The Matrix" to "1999", titleLines(Card("m603", ItemKind.Movie, "The Matrix", "1999")))
        assertEquals("Lord Snow" to "S1 · E3", titleLines(Card("s1399:1:3", ItemKind.Episode, "Lord Snow", null)))
    }
}
