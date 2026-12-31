package app.ftbtv.core.data.settings

import app.ftbtv.core.data.io.AtomicFiles
import app.ftbtv.core.model.Quality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File

/*
 * Desktop settings and per-show track choices as JSON files in DesktopPaths.dataDir (Android uses DataStore; the public
 * API, SettingsStore / TrackMemory / AppSettings from the shared sources, is the same).
 *
 * AppSettings isn't @Serializable (it's Android's class, unchanged), so it's mapped field by field like Android's
 * DataStoreSettingsStore does. A missing key or a value that doesn't parse keeps the default. When Android adds a
 * field to AppSettings, add it here too: JsonSettingsStoreTest.everyFieldIsPersisted fails until you do.
 */

internal val StoreJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
    prettyPrint = true
}

internal object SettingsJson {
    /** Number of AppSettings fields mapped below (checked by a test against the class). */
    const val FIELD_COUNT = 16

    fun encode(s: AppSettings): JsonObject = buildJsonObject {
        put("serverUrl", s.serverUrl)
        put("demoMode", s.demoMode)
        put("quality", s.quality?.name)
        put("autoplayNext", s.autoplayNext)
        put("audioPassthrough", s.audioPassthrough)
        put("tunneling", s.tunneling)
        put("preferredAudioLanguage", s.preferredAudioLanguage)
        put("preferredSubtitleLanguage", s.preferredSubtitleLanguage)
        put("subtitlesEnabled", s.subtitlesEnabled)
        put("subtitleStyle", buildJsonObject {
            val st = s.subtitleStyle
            put("size", st.size.name)
            put("color", st.color.name)
            put("background", st.background.name)
            put("edge", st.edge.name)
            put("position", st.position.name)
            put("bold", st.bold)
        })
        put("autoDownloadSubtitles", s.autoDownloadSubtitles)
        put("matchFrameRate", s.matchFrameRate)
        put("downloadMaxHeight", s.downloadMaxHeight)
        put("downloadMaxSizeGb", s.downloadMaxSizeGb)
        put("downloadWifiOnly", s.downloadWifiOnly)
        put("recentSearches", kotlinx.serialization.json.JsonArray(s.recentSearches.map { JsonPrimitive(it) }))
    }

    fun decode(o: JsonObject, d: AppSettings): AppSettings {
        val st = o["subtitleStyle"] as? JsonObject ?: JsonObject(emptyMap())
        val ds = d.subtitleStyle
        return AppSettings(
            serverUrl = o.str("serverUrl")?.takeIf { it.isNotBlank() } ?: d.serverUrl,
            demoMode = o.bool("demoMode") ?: d.demoMode,
            quality = if (o.isNull("quality")) null else o.str("quality")?.let { q -> Quality.entries.firstOrNull { it.name == q } } ?: d.quality,
            autoplayNext = o.bool("autoplayNext") ?: d.autoplayNext,
            audioPassthrough = o.bool("audioPassthrough") ?: d.audioPassthrough,
            tunneling = o.bool("tunneling") ?: d.tunneling,
            preferredAudioLanguage = if (o.isNull("preferredAudioLanguage")) null else o.str("preferredAudioLanguage") ?: d.preferredAudioLanguage,
            preferredSubtitleLanguage = if (o.isNull("preferredSubtitleLanguage")) null else o.str("preferredSubtitleLanguage") ?: d.preferredSubtitleLanguage,
            subtitlesEnabled = o.bool("subtitlesEnabled") ?: d.subtitlesEnabled,
            subtitleStyle = SubtitleStyle(
                size = enumOr(st.str("size"), ds.size),
                color = enumOr(st.str("color"), ds.color),
                background = enumOr(st.str("background"), ds.background),
                edge = enumOr(st.str("edge"), ds.edge),
                position = enumOr(st.str("position"), ds.position),
                bold = st.bool("bold") ?: ds.bold,
            ),
            autoDownloadSubtitles = o.bool("autoDownloadSubtitles") ?: d.autoDownloadSubtitles,
            matchFrameRate = o.bool("matchFrameRate") ?: d.matchFrameRate,
            downloadMaxHeight = if (o.isNull("downloadMaxHeight")) null else o.int("downloadMaxHeight") ?: d.downloadMaxHeight,
            downloadMaxSizeGb = o.int("downloadMaxSizeGb") ?: d.downloadMaxSizeGb,
            downloadWifiOnly = o.bool("downloadWifiOnly") ?: d.downloadWifiOnly,
            recentSearches = (o["recentSearches"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { c -> c.isNotBlank() } }
                ?: d.recentSearches,
        )
    }

    private fun JsonObject.prim(k: String): JsonPrimitive? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.isNull(k: String) = this[k] is JsonNull
    private fun JsonObject.str(k: String): String? = prim(k)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.bool(k: String): Boolean? = prim(k)?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonObject.int(k: String): Int? = prim(k)?.takeIf { !it.isString }?.intOrNull
}

/**
 * `settings.json`. The first read is synchronous (once at startup, a few ms) so the server URL and demo flag are known
 * before the first request; writes are atomic and finish before [update] returns.
 */
class JsonSettingsStore(
    private val file: File,
    private val defaults: AppSettings = DESKTOP_DEFAULTS,
) : SettingsStore {
    companion object {
        /**
         * Desktop defaults for values not stored yet: like Android's AppSettings, except audio passthrough is off (on
         * Windows it means WASAPI exclusive bitstreaming, i.e. silence on ordinary speakers/headphones).
         */
        val DESKTOP_DEFAULTS = AppSettings(audioPassthrough = false)
    }

    private val lock = Mutex()
    private val state = MutableStateFlow(read())
    override val settings: StateFlow<AppSettings> = state.asStateFlow()

    override suspend fun update(transform: (AppSettings) -> AppSettings) = lock.withLock {
        val next = transform(state.value)
        withContext(Dispatchers.IO) { AtomicFiles.writeText(file, StoreJson.encodeToString(JsonElement.serializer(), stored(next))) }
        state.value = next
    }

    /** An address that is just this build's default isn't written, so a later build can bring a new default. */
    private fun stored(s: AppSettings): JsonObject {
        val all = SettingsJson.encode(s)
        return if (s.serverUrl == defaults.serverUrl) JsonObject(all - "serverUrl") else all
    }

    private fun read(): AppSettings {
        val text = AtomicFiles.readTextOrNull(file) ?: return defaults
        val obj = runCatching { StoreJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return defaults
        return SettingsJson.decode(obj, defaults)
    }
}

/** `track_choices.json`: `{ "s1399": { "audioLanguage": "en", ... } }`, cached in memory. */
class JsonTrackMemory(private val file: File) : TrackMemory {
    private val serializer = MapSerializer(String.serializer(), TrackChoice.serializer())
    private val lock = Mutex()
    private var cache: Map<String, TrackChoice>? = null

    private fun loaded(): Map<String, TrackChoice> = cache ?: (
        AtomicFiles.readTextOrNull(file)?.let { runCatching { StoreJson.decodeFromString(serializer, it) }.getOrNull() } ?: emptyMap()
        ).also { cache = it }

    override suspend fun get(key: String): TrackChoice? = lock.withLock { withContext(Dispatchers.IO) { loaded()[key] } }

    override suspend fun put(key: String, choice: TrackChoice) = lock.withLock {
        withContext(Dispatchers.IO) {
            val next = loaded() + (key to choice)
            AtomicFiles.writeText(file, StoreJson.encodeToString(serializer, next))
            cache = next
        }
    }
}
