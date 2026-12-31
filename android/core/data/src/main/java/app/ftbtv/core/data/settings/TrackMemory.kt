package app.ftbtv.core.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ftbtv.core.model.FtJson
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable

/** The user's manual audio/subtitle choice for a show (or movie), by language so it carries over to later episodes. */
@Serializable
data class TrackChoice(
    val audioLanguage: String? = null,
    /** null = not chosen; false = user turned subtitles off; true = on in [subtitleLanguage]. */
    val subtitlesOn: Boolean? = null,
    val subtitleLanguage: String? = null,
)

/** Remembers [TrackChoice] per key (show id for episodes, item id for movies). */
interface TrackMemory {
    suspend fun get(key: String): TrackChoice?
    suspend fun put(key: String, choice: TrackChoice)

    companion object {
        /** `s1399:1:3` → `s1399`; movies keep their id. */
        fun keyFor(itemId: String): String = if (itemId.startsWith("s")) itemId.substringBefore(':') else itemId
    }
}

class InMemoryTrackMemory : TrackMemory {
    private val map = mutableMapOf<String, TrackChoice>()
    override suspend fun get(key: String) = synchronized(map) { map[key] }
    override suspend fun put(key: String, choice: TrackChoice) = synchronized(map) { map[key] = choice }
}

class DataStoreTrackMemory(private val dataStore: DataStore<Preferences>) : TrackMemory {
    override suspend fun get(key: String): TrackChoice? =
        dataStore.data.first()[stringPreferencesKey(key)]?.let {
            runCatching { FtJson.decodeFromString(TrackChoice.serializer(), it) }.getOrNull()
        }

    override suspend fun put(key: String, choice: TrackChoice) {
        dataStore.edit { it[stringPreferencesKey(key)] = FtJson.encodeToString(TrackChoice.serializer(), choice) }
    }
}
