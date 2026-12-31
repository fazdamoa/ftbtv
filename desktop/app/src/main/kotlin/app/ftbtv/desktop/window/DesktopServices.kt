package app.ftbtv.desktop.window

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Frame
import java.awt.Image
import java.awt.Rectangle
import java.awt.Window

/**
 * Desktop-only things the screens need beyond the shared `AppContainer`: the desktop prefs, the main window (the
 * player hides it while its own video window is open), whether libmpv can play, and the active playback (so quitting
 * can report `stop`). Provided by `main()` through [LocalDesktopServices]; tests get in-memory defaults.
 */
class DesktopServices(
    val prefs: DesktopPrefs = DesktopPrefs.inMemory(),
    val mainWindow: MainWindowHost = MainWindowHost(),
    /** Null when the video player can be used; otherwise why not (libmpv missing / failed to load). */
    val playerUnavailableReason: () -> String? = { null },
    /** Where libmpv is looked up (About → diagnostics). */
    val mpvDir: String? = null,
    val activePlayback: ActivePlayback = ActivePlayback(),
    /**
     * Where the player's video window is hosted (`PlayerWindowHost`, composed by `main()` at application level). Null:
     * the player draws its overlay inside the main window instead (tests, no libmpv engine).
     */
    val playerWindows: app.ftbtv.desktop.player.PlayerWindows? = null,
)

val LocalDesktopServices = staticCompositionLocalOf { DesktopServices() }

/**
 * The main app window as the player sees it. While a video plays, the player's own native frame (mpv renders into it)
 * takes the main window's place: same bounds/maximised state, and the main window is hidden ([playerActive]) so there
 * is one window and one taskbar button. Leaving the player shows the main window again.
 */
class MainWindowHost {
    /** Set by `main()` once the Compose window exists. */
    var window: Window? = null

    /** True while the player's video window replaces the main window (main() binds this to `Window(visible = …)`). */
    var playerActive by mutableStateOf(false)
        private set

    /** The player's frame while open (focused by a second launch, see SingleInstance). */
    @Volatile var playerFrame: Frame? = null

    fun playerWindowOpen(active: Boolean) {
        playerActive = active
        if (!active) playerFrame = null
    }

    /** Main window's bounds and whether it is maximised (for placing the video window over it). */
    fun placement(): Pair<Rectangle, Boolean>? {
        val w = window ?: return null
        val maximized = (w as? Frame)?.let { (it.extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH } ?: false
        return w.bounds to maximized
    }

    val icons: List<Image> get() = window?.iconImages.orEmpty()

    /** Brings whichever window is in use to the front (second launch, update prompt …). On the EDT. */
    fun bringToFront() {
        val target: Window = playerFrame?.takeIf { it.isDisplayable } ?: window ?: return
        (target as? Frame)?.let { if ((it.extendedState and Frame.ICONIFIED) != 0) it.extendedState = it.extendedState and Frame.ICONIFIED.inv() }
        target.isVisible = true
        target.toFront()
        target.requestFocus()
    }
}

/**
 * The playback currently on screen (at most one). The player registers a stop action; quitting the app calls
 * [stopAndFlush] so the `stop` progress report is sent before the JVM exits.
 */
class ActivePlayback {
    @Volatile private var stopper: (() -> Unit)? = null

    val isActive: Boolean get() = stopper != null

    fun register(stop: () -> Unit) {
        stopper = stop
    }

    fun unregister(stop: () -> Unit) {
        if (stopper === stop) stopper = null
    }

    /**
     * Stops the active playback (the controller sends `stop` on [appScope]) and waits up to [timeoutMs] for the
     * fire-and-forget reports it started. Must not block the EDT: call from a coroutine.
     */
    suspend fun stopAndFlush(appScope: CoroutineScope, timeoutMs: Long = 2_500) {
        val stop = stopper ?: return
        val root: Job = appScope.coroutineContext.job
        val before = root.children.toSet()
        runCatching { stop() }
        stopper = null
        val started = root.children.filter { it !in before }.toList()
        withTimeoutOrNull(timeoutMs) { started.forEach { it.join() } }
    }
}
