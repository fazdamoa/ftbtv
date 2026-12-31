package app.ftbtv.core.player

import app.ftbtv.core.model.SubtitleResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoSubtitlesTest {
    private val on = ResolvedTrackPreferences(listOf("en"), listOf("en", "de"), subtitlesOn = true)
    private val off = ResolvedTrackPreferences(listOf("en"), emptyList(), subtitlesOn = false)
    private val audioOnly = TrackLists(audio = listOf(TrackInfo("0:0", TrackType.Audio, "English", "en", "AAC")))

    private fun decide(
        auto: Boolean = true, service: Boolean = true, tried: Boolean = false,
        prefs: ResolvedTrackPreferences? = on, tracks: TrackLists = audioOnly,
    ) = AutoSubtitles.languageToFetch(auto, service, tried, prefs, tracks)

    private fun text(lang: String, forced: Boolean = false, supported: Boolean = true) =
        TrackInfo("1:0", TrackType.Text, lang, lang, "SRT", forced = forced, supported = supported)

    @Test fun fetches_whenNoEmbeddedTrackInPreferredLanguage() {
        assertEquals("en", decide())
        assertEquals("en", decide(tracks = audioOnly.copy(subtitles = listOf(text("fr")))))
        // Forced-only or unsupported English tracks don't count as "has English subtitles".
        assertEquals("en", decide(tracks = audioOnly.copy(subtitles = listOf(text("en", forced = true)))))
        assertEquals("en", decide(tracks = audioOnly.copy(subtitles = listOf(text("en", supported = false)))))
    }

    @Test fun skips_whenEmbeddedExists_including3LetterCodes() {
        assertNull(decide(tracks = audioOnly.copy(subtitles = listOf(text("en")))))
        assertNull(decide(tracks = audioOnly.copy(subtitles = listOf(text("eng")))))
        assertNull(decide(prefs = on.copy(textLanguages = listOf("de")), tracks = audioOnly.copy(subtitles = listOf(text("ger")))))
    }

    @Test fun skips_whenOffUnavailableTriedOrTracksUnknown() {
        assertNull(decide(auto = false))
        assertNull(decide(service = false))
        assertNull(decide(tried = true))
        assertNull(decide(prefs = off))
        assertNull(decide(prefs = null))
        assertNull(decide(tracks = TrackLists()))
    }

    private fun result(id: String, lang: String = "en", hash: Boolean = false, forced: Boolean = false) =
        SubtitleResult(id, lang, hashMatch = hash, forced = forced)

    @Test fun best_prefersHashMatch_thenServerOrder_skipsForcedAndOtherLanguages() {
        assertEquals("b", AutoSubtitles.best(listOf(result("a"), result("b", hash = true), result("c")), "en")!!.subtitleId)
        assertEquals("a", AutoSubtitles.best(listOf(result("a"), result("c")), "en")!!.subtitleId)
        assertEquals("c", AutoSubtitles.best(listOf(result("f", forced = true, hash = true), result("x", lang = "fr"), result("c")), "en")!!.subtitleId)
        assertNull(AutoSubtitles.best(listOf(result("x", lang = "fr")), "en"))
        assertNull(AutoSubtitles.best(emptyList(), "en"))
    }
}
