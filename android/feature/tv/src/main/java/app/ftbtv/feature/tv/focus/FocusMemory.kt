package app.ftbtv.feature.tv.focus

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.node.ModifierNodeElement

/**
 * Remembers which element of a screen had focus, by a stable string key, so the screen can put focus back on it when
 * the user returns (from Detail, the Player, or the navigation rail). Pure logic; Compose glue is [FocusRestorer].
 */
class FocusMemory(lastKey: String? = null) {
    var lastKey: String? = lastKey
        private set

    fun onFocused(key: String) {
        lastKey = key
    }

    fun forget() {
        lastKey = null
    }

    /**
     * The key to focus now: the remembered one if it still exists on screen ([isAvailable]), else [fallback] (e.g.
     * the first card or the Play button), else null.
     */
    fun target(isAvailable: (String) -> Boolean, fallback: String?): String? =
        lastKey?.takeIf(isAvailable) ?: fallback?.takeIf(isAvailable)

    companion object {
        val saver: Saver<FocusMemory, String> = Saver(save = { it.lastKey ?: "" }, restore = { FocusMemory(it.ifEmpty { null }) })
    }
}

/** Stable focus keys. Row cards are keyed by row *and* card, because the same title can appear in several rows. */
object FocusKeys {
    fun card(rowId: String, cardId: String) = "card:$rowId/$cardId"
    fun grid(cardId: String) = "grid:$cardId"
    fun episode(episodeId: String) = "ep:$episodeId"
    fun button(name: String) = "btn:$name"

    /** The row id of a [card] key, or null. */
    fun rowOf(key: String?): String? = key?.takeIf { it.startsWith("card:") }?.removePrefix("card:")?.substringBefore('/')
}

/**
 * Per-screen registry of [FocusRequester]s keyed by [FocusKeys] plus a saveable [FocusMemory].
 * `Modifier.restorableFocus(restorer, key)` on each focusable; `LaunchedEffect(ready) { restorer.restore(default) }`.
 */
@Stable
class FocusRestorer(val memory: FocusMemory) {
    private val requesters = HashMap<String, FocusRequester>()
    private val attached = HashSet<String>()

    fun requester(key: String): FocusRequester = requesters.getOrPut(key) { FocusRequester() }

    internal fun attach(key: String) { attached += key }
    internal fun detach(key: String) { attached -= key }

    fun isAttached(key: String) = key in attached

    /**
     * Moves focus to the remembered element (or [fallback]). Lazy lists compose their items a frame or two after
     * the screen appears, so this retries for a few frames. Returns true if focus was placed.
     */
    suspend fun restore(fallback: String?, frames: Int = 12): Boolean {
        // Let freshly composed surfaces subscribe to their interaction source first, or the focus highlight is lost.
        withFrameNanos { }
        repeat(frames) {
            val key = memory.target(::isAttached, fallback)
            if (key != null && runCatching { requester(key).requestFocus(FocusDirection.Enter) }.getOrDefault(false)) return true
            withFrameNanos { }
        }
        return false
    }

    /** Focuses [key] now (retrying a few frames). */
    suspend fun focus(key: String, frames: Int = 12): Boolean {
        // Let freshly composed surfaces subscribe to their interaction source first, or the focus highlight is lost.
        withFrameNanos { }
        repeat(frames) {
            if (isAttached(key) && runCatching { requester(key).requestFocus(FocusDirection.Enter) }.getOrDefault(false)) return true
            withFrameNanos { }
        }
        return false
    }
}

@Composable
fun rememberFocusRestorer(): FocusRestorer {
    val memory = rememberSaveable(saver = FocusMemory.saver) { FocusMemory() }
    return remember(memory) { FocusRestorer(memory) }
}

/** Registers this focusable under [key] and records it in the memory whenever it gains focus. */
fun Modifier.restorableFocus(restorer: FocusRestorer, key: String, onFocused: (() -> Unit)? = null): Modifier =
    this
        .focusRequester(restorer.requester(key))
        .then(AttachModifier(restorer, key))
        .onFocusChanged {
            if (it.hasFocus) {
                restorer.memory.onFocused(key)
                onFocused?.invoke()
            }
        }

/** Tracks whether the element with [key] is currently composed (so restore() doesn't target scrolled-away items). */
private data class AttachModifier(val restorer: FocusRestorer, val key: String) : ModifierNodeElement<AttachNode>() {
    override fun create() = AttachNode(restorer, key)
    override fun update(node: AttachNode) {
        if (node.key != key || node.restorer !== restorer) {
            node.restorer.detach(node.key)
            node.restorer = restorer
            node.key = key
            if (node.isAttached) restorer.attach(key)
        }
    }
}

private class AttachNode(var restorer: FocusRestorer, var key: String) : Modifier.Node() {
    override fun onAttach() = restorer.attach(key)
    override fun onDetach() = restorer.detach(key)
}
