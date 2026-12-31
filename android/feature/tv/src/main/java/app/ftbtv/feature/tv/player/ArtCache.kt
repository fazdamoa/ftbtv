package app.ftbtv.feature.tv.player

import androidx.compose.runtime.Immutable
import app.ftbtv.core.model.CardFields

/** What the player's loading screen shows before `/v1/play` answers (we only have an item id until then). */
@Immutable
data class ArtHint(val title: String, val subtitle: String?, val backdrop: String?)

/**
 * Tiny in-memory map of item id → art, filled when the user starts playback from a card or Detail, so the
 * "Finding the best version…" screen can show the right backdrop and title instantly.
 */
object ArtCache {
    private const val MAX = 64
    private val map = object : LinkedHashMap<String, ArtHint>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArtHint>?) = size > MAX
    }

    @Synchronized
    fun put(item: CardFields) {
        map[item.id] = ArtHint(item.title, item.subtitle, item.images.backdrop ?: item.images.still ?: item.images.poster)
    }

    /** Art of [item] stored under another id (e.g. a show's backdrop for its next-up episode). */
    @Synchronized
    fun put(id: String, item: CardFields) {
        map[id] = ArtHint(item.title, item.subtitle, item.images.backdrop ?: item.images.still ?: item.images.poster)
    }

    @Synchronized
    fun get(itemId: String): ArtHint? = map[itemId]
}
