package app.ftbtv.core.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ftbtv.core.model.Quality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

data class AppSettings(
    /** The server's address as [app.ftbtv.core.data.net.ServerAddress] normalises it; empty = not set up yet. */
    val serverUrl: String = "",
    /** Use FakeFtbtvApi instead of the server (debug builds only). */
    val demoMode: Boolean = false,
    /** null = automatic (TV: best, phone/tablet: balanced). */
    val quality: Quality? = null,
    val autoplayNext: Boolean = true,
    /** Send AC3/E-AC3/DTS/TrueHD to the TV/AVR untouched when the audio output supports it. */
    val audioPassthrough: Boolean = true,
    /** Tunneled playback (some TVs: smoother A/V sync, but breaks on others). */
    val tunneling: Boolean = false,
    /** ISO 639 code, e.g. "en"; null = device locale (then English). Per-show manual choices override this. */
    val preferredAudioLanguage: String? = null,
    val preferredSubtitleLanguage: String? = null,
    val subtitlesEnabled: Boolean = false,
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    /**
     * With subtitles on and no embedded track in the preferred language, search OpenSubtitles after playback starts
     * and side-load the best match (hash match first).
     */
    val autoDownloadSubtitles: Boolean = false,
    /** TV: switch the display to the video's frame rate (e.g. 23.976 Hz for films) while playing. */
    val matchFrameRate: Boolean = true,
    /** Downloads: highest resolution to fetch; null = whatever the phone's screen can show. */
    val downloadMaxHeight: Int? = 1080,
    /** Downloads: skip files bigger than this; 0 = no limit. */
    val downloadMaxSizeGb: Int = 10,
    /** Downloads wait for Wi-Fi (or another unmetered network). */
    val downloadWifiOnly: Boolean = true,
    /** Search queries that led to a title, newest first (max [MAX_RECENT_SEARCHES]). Kept on this device only. */
    val recentSearches: List<String> = emptyList(),
)

const val MAX_RECENT_SEARCHES = 8

/** [list] with [query] moved to the front (case-insensitive de-dupe), capped at [MAX_RECENT_SEARCHES]. */
fun withRecentSearch(list: List<String>, query: String): List<String> {
    val q = query.trim()
    if (q.isEmpty()) return list
    return (listOf(q) + list.filterNot { it.equals(q, ignoreCase = true) }).take(MAX_RECENT_SEARCHES)
}

interface SettingsStore {
    val settings: StateFlow<AppSettings>
    val current: AppSettings get() = settings.value
    suspend fun update(transform: (AppSettings) -> AppSettings)
}

class InMemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private val state = MutableStateFlow(initial)
    override val settings: StateFlow<AppSettings> = state.asStateFlow()
    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        state.value = transform(state.value)
    }
}

/**
 * DataStore-backed settings. The first read is blocking (a few ms, once at startup) so the base URL and demo flag
 * are known before the first request.
 */
class DataStoreSettingsStore(
    private val dataStore: DataStore<Preferences>,
    private val defaults: AppSettings = AppSettings(),
) : SettingsStore {

    private val state = MutableStateFlow(runBlocking { read(dataStore.data.first()) })
    override val settings: StateFlow<AppSettings> = state.asStateFlow()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(state.value)
        dataStore.edit { p ->
            // An address baked into the build is not copied here, so a later build can move the server.
            if (next.serverUrl.isBlank() || next.serverUrl == defaults.serverUrl) p.remove(SERVER_URL) else p[SERVER_URL] = next.serverUrl
            p[DEMO] = next.demoMode
            if (next.quality != null) p[QUALITY] = next.quality.name else p.remove(QUALITY)
            p[AUTOPLAY] = next.autoplayNext
            p[PASSTHROUGH] = next.audioPassthrough
            p[TUNNELING] = next.tunneling
            next.preferredAudioLanguage?.let { p[AUDIO_LANG] = it } ?: p.remove(AUDIO_LANG)
            next.preferredSubtitleLanguage?.let { p[SUB_LANG] = it } ?: p.remove(SUB_LANG)
            p[SUBS] = next.subtitlesEnabled
            val st = next.subtitleStyle
            p[SUB_SIZE] = st.size.name
            p[SUB_COLOR] = st.color.name
            p[SUB_BG] = st.background.name
            p[SUB_EDGE] = st.edge.name
            p[SUB_POS] = st.position.name
            p[SUB_BOLD] = st.bold
            p[SUB_AUTO] = next.autoDownloadSubtitles
            p[MATCH_FPS] = next.matchFrameRate
            p[DL_HEIGHT] = next.downloadMaxHeight ?: 0
            p[DL_SIZE] = next.downloadMaxSizeGb
            p[DL_WIFI] = next.downloadWifiOnly
            p[RECENT] = next.recentSearches.joinToString("\n")
        }
        state.value = next
    }

    private fun read(p: Preferences) = AppSettings(
        serverUrl = p[SERVER_URL]?.ifBlank { null } ?: defaults.serverUrl,
        demoMode = p[DEMO] ?: defaults.demoMode,
        quality = p[QUALITY]?.let { q -> Quality.entries.firstOrNull { it.name == q } } ?: defaults.quality,
        autoplayNext = p[AUTOPLAY] ?: defaults.autoplayNext,
        audioPassthrough = p[PASSTHROUGH] ?: defaults.audioPassthrough,
        tunneling = p[TUNNELING] ?: defaults.tunneling,
        preferredAudioLanguage = p[AUDIO_LANG] ?: defaults.preferredAudioLanguage,
        preferredSubtitleLanguage = p[SUB_LANG] ?: defaults.preferredSubtitleLanguage,
        subtitlesEnabled = p[SUBS] ?: defaults.subtitlesEnabled,
        subtitleStyle = defaults.subtitleStyle.let { d ->
            SubtitleStyle(
                size = enumOr(p[SUB_SIZE], d.size),
                color = enumOr(p[SUB_COLOR], d.color),
                background = enumOr(p[SUB_BG], d.background),
                edge = enumOr(p[SUB_EDGE], d.edge),
                position = enumOr(p[SUB_POS], d.position),
                bold = p[SUB_BOLD] ?: d.bold,
            )
        },
        autoDownloadSubtitles = p[SUB_AUTO] ?: defaults.autoDownloadSubtitles,
        matchFrameRate = p[MATCH_FPS] ?: defaults.matchFrameRate,
        downloadMaxHeight = p[DL_HEIGHT]?.let { h -> h.takeIf { it > 0 } } ?: if (p[DL_HEIGHT] == 0) null else defaults.downloadMaxHeight,
        downloadMaxSizeGb = p[DL_SIZE] ?: defaults.downloadMaxSizeGb,
        downloadWifiOnly = p[DL_WIFI] ?: defaults.downloadWifiOnly,
        recentSearches = p[RECENT]?.split('\n')?.filter { it.isNotBlank() } ?: defaults.recentSearches,
    )

    private companion object {
        val SERVER_URL = stringPreferencesKey("server_url")
        val DEMO = booleanPreferencesKey("demo_mode")
        val QUALITY = stringPreferencesKey("quality")
        val AUTOPLAY = booleanPreferencesKey("autoplay_next")
        val PASSTHROUGH = booleanPreferencesKey("audio_passthrough")
        val TUNNELING = booleanPreferencesKey("tunneling")
        val AUDIO_LANG = stringPreferencesKey("audio_lang")
        val SUB_LANG = stringPreferencesKey("subtitle_lang")
        val SUBS = booleanPreferencesKey("subtitles_enabled")
        val SUB_SIZE = stringPreferencesKey("subtitle_size")
        val SUB_COLOR = stringPreferencesKey("subtitle_color")
        val SUB_BG = stringPreferencesKey("subtitle_background")
        val SUB_EDGE = stringPreferencesKey("subtitle_edge")
        val SUB_POS = stringPreferencesKey("subtitle_position")
        val SUB_BOLD = booleanPreferencesKey("subtitle_bold")
        val SUB_AUTO = booleanPreferencesKey("subtitle_auto_download")
        val MATCH_FPS = booleanPreferencesKey("match_frame_rate")
        val DL_HEIGHT = intPreferencesKey("download_max_height")
        val DL_SIZE = intPreferencesKey("download_max_size_gb")
        val DL_WIFI = booleanPreferencesKey("download_wifi_only")
        val RECENT = stringPreferencesKey("recent_searches")
    }
}
