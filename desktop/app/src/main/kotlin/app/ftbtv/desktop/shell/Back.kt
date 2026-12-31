package app.ftbtv.desktop.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/*
 * Desktop "Back": Backspace (outside text fields, which consume it), Esc, Alt+Left and the mouse back button. The
 * shell (Shell.kt) catches them at the root and asks the [BackDispatcher] first, so an open panel/menu closes before
 * the screen is popped. Screens register with [BackHandler] (same shape as androidx.activity's).
 */

/** One registered back handler. */
class BackEntry internal constructor(var enabled: Boolean, var onBack: () -> Unit)

/** Last-registered enabled handler wins (panels are composed after the screen that opens them). */
class BackDispatcher {
    private val entries = mutableListOf<BackEntry>()

    internal fun add(e: BackEntry) { entries += e }
    internal fun remove(e: BackEntry) { entries -= e }

    /** Runs the topmost enabled handler; false when none handled it (the shell then pops the back stack). */
    fun dispatch(): Boolean {
        val e = entries.lastOrNull { it.enabled } ?: return false
        e.onBack()
        return true
    }
}

val LocalBackDispatcher = staticCompositionLocalOf<BackDispatcher?> { null }

/** Intercepts Back while [enabled] (e.g. to close a side panel). No-op outside the shell (screenshots). */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val dispatcher = LocalBackDispatcher.current ?: return
    val entry = remember { BackEntry(enabled, onBack) }
    SideEffect {
        entry.enabled = enabled
        entry.onBack = onBack
    }
    DisposableEffect(dispatcher, entry) {
        dispatcher.add(entry)
        onDispose { dispatcher.remove(entry) }
    }
}

/** Backspace (no modifiers), Esc, Alt+Left, or the keyboard's Browser Back key. Key-down only. */
fun isBackKey(e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val plain = !e.isCtrlPressed && !e.isAltPressed && !e.isShiftPressed && !e.isMetaPressed
    return when (e.key) {
        Key.Backspace, Key.Escape -> plain
        Key.DirectionLeft -> e.isAltPressed && !e.isCtrlPressed && !e.isShiftPressed
        Key.Back -> true
        else -> false
    }
}
