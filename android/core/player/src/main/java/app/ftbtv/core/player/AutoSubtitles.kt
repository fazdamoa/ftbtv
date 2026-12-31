package app.ftbtv.core.player

import app.ftbtv.core.model.SubtitleResult
import java.util.Locale

/** Pure decisions for "Download subtitles automatically" (unit-tested; the ViewModel does the I/O). */
object AutoSubtitles {

    /**
     * The language to fetch online subtitles for, or null when nothing should happen: the setting is off, the server
     * has no OpenSubtitles, subtitles are off for this title, we already tried, the tracks aren't known yet, or an
     * embedded (non-forced) track in the preferred language exists.
     */
    fun languageToFetch(
        autoDownload: Boolean,
        serviceEnabled: Boolean,
        alreadyTried: Boolean,
        prefs: ResolvedTrackPreferences?,
        tracks: TrackLists,
    ): String? {
        if (!autoDownload || !serviceEnabled || alreadyTried || prefs == null || !prefs.subtitlesOn) return null
        if (tracks.audio.isEmpty() && tracks.video.isEmpty()) return null
        val language = prefs.textLanguages.firstOrNull()?.let(::iso1) ?: return null
        val hasEmbedded = tracks.subtitles.any { !it.forced && it.supported && iso1(it.language) == language }
        return if (hasEmbedded) null else language
    }

    /** Best result for [language]: a hash match first, then the server's order; forced-only tracks are skipped. */
    fun best(results: List<SubtitleResult>, language: String): SubtitleResult? {
        val candidates = results.filter { iso1(it.language) == iso1(language) && !it.forced }
        return candidates.firstOrNull { it.hashMatch } ?: candidates.firstOrNull()
    }

    private val ISO3_TO_1: Map<String, String> by lazy {
        Locale.getISOLanguages().associateBy { runCatching { Locale(it).isO3Language }.getOrDefault(it) } +
            mapOf("fre" to "fr", "ger" to "de", "dut" to "nl", "chi" to "zh", "cze" to "cs", "gre" to "el", "per" to "fa", "rum" to "ro", "slo" to "sk")
    }

    /** "eng"/"en-US"/"EN" → "en". */
    fun iso1(code: String?): String? {
        val c = TrackPreferences.normalize(code) ?: return null
        return if (c.length == 3) ISO3_TO_1[c] ?: c else c
    }
}
