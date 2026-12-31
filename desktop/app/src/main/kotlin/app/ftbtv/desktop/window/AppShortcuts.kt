package app.ftbtv.desktop.window

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.navigation.NavHostController
import app.ftbtv.core.ui.nav.Route
import java.lang.ref.WeakReference

/** App-wide shortcuts of the main window. */
enum class AppShortcut { Search }

/**
 * App-wide keyboard shortcuts (main window `onPreviewKeyEvent`, see Main.kt): **Ctrl+F → Search**.
 *
 * Hook for the shell: set [onSearch] to handle it yourself (e.g. open the Search section and focus its field). Without
 * a handler, Ctrl+F navigates the bound NavHost ([bindNavigation], called from settingsGraph) to [Route.Search] with
 * the rail's single-top/state-restoring options.
 */
object AppShortcuts {
    /** Shell override for Ctrl+F. */
    @Volatile var onSearch: (() -> Unit)? = null

    private var nav: WeakReference<NavHostController>? = null

    fun bindNavigation(controller: NavHostController) {
        nav = WeakReference(controller)
    }

    /** Pure mapping (unit-tested). */
    fun shortcutFor(key: Key, ctrl: Boolean, shift: Boolean = false, alt: Boolean = false, meta: Boolean = false): AppShortcut? = when {
        (ctrl || meta) && !alt && !shift && key == Key.F -> AppShortcut.Search
        else -> null
    }

    /** Main window preview handler: true if the key was an app shortcut. */
    fun handle(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        return when (shortcutFor(e.key, e.isCtrlPressed, e.isShiftPressed, e.isAltPressed, e.isMetaPressed)) {
            AppShortcut.Search -> openSearch()
            null -> false
        }
    }

    fun openSearch(): Boolean {
        onSearch?.let { it(); return true }
        val controller = nav?.get() ?: return false
        runCatching {
            controller.navigate(Route.Search) {
                popUpTo(Route.Home) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
        return true
    }
}
