package app.ftbtv.desktop.mpv.video

import java.awt.event.InputEvent
import java.awt.event.KeyEvent

/**
 * AWT key events → mpv key names for `keypress` (built-in-controls mode). Keys always come from AWT: an embedded mpv
 * child window doesn't reliably get keyboard focus (and `input-vo-keyboard=no`).
 *
 * Non-character keys are taken from KEY_PRESSED (with Ctrl/Alt/Shift/Meta prefixes); characters from KEY_TYPED (the
 * character already includes Shift), except with Ctrl/Alt, where KEY_PRESSED's key code is used.
 */
object MpvKeys {
    private val SPECIAL = mapOf(
        KeyEvent.VK_SPACE to "SPACE", KeyEvent.VK_ENTER to "ENTER", KeyEvent.VK_ESCAPE to "ESC", KeyEvent.VK_TAB to "TAB",
        KeyEvent.VK_BACK_SPACE to "BS", KeyEvent.VK_DELETE to "DEL", KeyEvent.VK_INSERT to "INS",
        KeyEvent.VK_LEFT to "LEFT", KeyEvent.VK_RIGHT to "RIGHT", KeyEvent.VK_UP to "UP", KeyEvent.VK_DOWN to "DOWN",
        KeyEvent.VK_PAGE_UP to "PGUP", KeyEvent.VK_PAGE_DOWN to "PGDWN", KeyEvent.VK_HOME to "HOME", KeyEvent.VK_END to "END",
        KeyEvent.VK_KP_LEFT to "LEFT", KeyEvent.VK_KP_RIGHT to "RIGHT", KeyEvent.VK_KP_UP to "UP", KeyEvent.VK_KP_DOWN to "DOWN",
    ) + (1..12).associate { (KeyEvent.VK_F1 + it - 1) to "F$it" }

    /** Characters mpv names differently. */
    private val CHAR_NAMES = mapOf(' ' to "SPACE", '#' to "SHARP")

    private val MODIFIER_KEYS = setOf(KeyEvent.VK_SHIFT, KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_META, KeyEvent.VK_ALT_GRAPH, KeyEvent.VK_WINDOWS)

    /**
     * The mpv key name for this event, or null if it isn't one to forward (key releases, lone modifiers, a character's
     * KEY_PRESSED that will arrive again as KEY_TYPED).
     */
    fun fromAwt(id: Int, keyCode: Int, keyChar: Char, modifiersEx: Int): String? {
        val ctrl = modifiersEx and InputEvent.CTRL_DOWN_MASK != 0
        val alt = modifiersEx and InputEvent.ALT_DOWN_MASK != 0
        val shift = modifiersEx and InputEvent.SHIFT_DOWN_MASK != 0
        val meta = modifiersEx and InputEvent.META_DOWN_MASK != 0
        return when (id) {
            KeyEvent.KEY_PRESSED -> {
                if (keyCode in MODIFIER_KEYS) return null
                val special = SPECIAL[keyCode]
                when {
                    special != null -> prefix(ctrl, alt, shift, meta) + special
                    (ctrl || alt || meta) && (keyCode in KeyEvent.VK_A..KeyEvent.VK_Z || keyCode in KeyEvent.VK_0..KeyEvent.VK_9) ->
                        prefix(ctrl, alt, shift = false, meta) + keyCode.toChar().let { if (shift) it.uppercaseChar() else it.lowercaseChar() }
                    else -> null
                }
            }
            KeyEvent.KEY_TYPED -> {
                if (ctrl || alt || meta || keyChar == KeyEvent.CHAR_UNDEFINED || keyChar.isISOControl()) return null
                CHAR_NAMES[keyChar] ?: keyChar.toString()
            }
            else -> null
        }
    }

    fun fromAwt(e: KeyEvent): String? = fromAwt(e.id, e.keyCode, e.keyChar, e.modifiersEx)

    private fun prefix(ctrl: Boolean, alt: Boolean, shift: Boolean, meta: Boolean) = buildString {
        if (ctrl) append("Ctrl+")
        if (alt) append("Alt+")
        if (shift) append("Shift+")
        if (meta) append("Meta+")
    }

    /** What the host does instead of forwarding (mpv's default bindings for these would quit mpv or write files). */
    enum class Intercept { Close, ToggleFullscreen, ExitFullscreen, Drop }

    fun intercept(mpvKey: String): Intercept? = when (mpvKey) {
        "q", "Q", "Ctrl+c", "Ctrl+w" -> Intercept.Close
        "f", "F11", "Alt+ENTER" -> Intercept.ToggleFullscreen
        "ESC" -> Intercept.ExitFullscreen
        "s", "S", "Ctrl+s", "Alt+s", "Ctrl+S" -> Intercept.Drop // screenshots
        else -> null
    }
}
