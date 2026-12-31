package app.ftbtv.core.player

import app.ftbtv.core.data.settings.TrackChoice

/**
 * Language preferences applied when a stream is loaded.
 *
 * Why: some releases set a non-English default audio track (e.g. a WEB-DL whose first track is Turkish 2.0 with English
 * Atmos second). So we always pass explicit preferred audio languages instead of trusting the file's default flag.
 */
data class ResolvedTrackPreferences(
    /** In priority order, e.g. ["de", "en"]. */
    val audioLanguages: List<String>,
    /** Empty when subtitles are off: then only *forced* tracks matching the audio language are selected. */
    val textLanguages: List<String>,
    val subtitlesOn: Boolean,
)

object TrackPreferences {

    /**
     * Precedence for audio: the user's remembered choice for this show → the Settings preferred language →
     * the device locale → "en". Subtitles: off unless the remembered choice or Settings turns them on; forced
     * subtitles in the audio language are still selected while off (the engine ignores the file's "default" flag).
     */
    fun resolve(
        remembered: TrackChoice?,
        settingsAudioLanguage: String?,
        settingsSubtitleLanguage: String?,
        settingsSubtitlesEnabled: Boolean,
        deviceLanguage: String?,
    ): ResolvedTrackPreferences {
        val audio = listOf(remembered?.audioLanguage, settingsAudioLanguage, deviceLanguage, "en")
            .mapNotNull(::normalize).distinct()
        val subtitlesOn = remembered?.subtitlesOn ?: settingsSubtitlesEnabled
        val text = if (!subtitlesOn) {
            emptyList()
        } else {
            listOf(remembered?.subtitleLanguage, settingsSubtitleLanguage, settingsAudioLanguage, deviceLanguage, "en")
                .mapNotNull(::normalize).distinct()
        }
        return ResolvedTrackPreferences(audio, text, subtitlesOn)
    }

    /** "eng"/"en-US"/"EN" → "en"-ish normalisation (Media3 also normalises 3-letter codes itself). */
    fun normalize(code: String?): String? {
        val c = code?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "und" } ?: return null
        return c.substringBefore('-').substringBefore('_')
    }
}
