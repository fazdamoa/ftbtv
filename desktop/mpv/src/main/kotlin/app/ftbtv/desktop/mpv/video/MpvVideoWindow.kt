package app.ftbtv.desktop.mpv.video

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.DialogWindow
import app.ftbtv.desktop.mpv.MpvEngine
import kotlinx.coroutines.delay
import java.awt.BorderLayout
import java.awt.Dialog
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import javax.swing.JFrame
import javax.swing.SwingUtilities
import javax.swing.WindowConstants

/** What the overlay content can see and do. */
@Stable
class MpvOverlayScope internal constructor(
    private val toggle: () -> Unit,
) {
    /** False after [MpvVideoWindowDefaults.HIDE_AFTER_MS] without mouse/keyboard activity (the cursor is hidden too). */
    var controlsVisible by mutableStateOf(true)
        internal set

    var isFullscreen by mutableStateOf(false)
        internal set

    internal var lastActivity by mutableLongStateOf(System.currentTimeMillis())
    internal var held by mutableStateOf(false)

    /** Mouse moved / key pressed: show the controls and restart the hide timer. */
    fun showControls() {
        lastActivity = System.currentTimeMillis()
        controlsVisible = true
    }

    /** Keep the controls (and cursor) visible, e.g. while paused or while a menu/panel is open. */
    fun holdControls(hold: Boolean) {
        held = hold
        if (hold) showControls()
    }

    fun toggleFullscreen() = toggle()
}

object MpvVideoWindowDefaults {
    const val HIDE_AFTER_MS = 3_000L
    const val WIDTH = 1280
    const val HEIGHT = 720

    /** Height (px) of the opaque controls strip used when the system can't do translucent windows. */
    const val STRIP_HEIGHT = 140

    fun translucencySupported(window: java.awt.Window): Boolean = runCatching {
        val device = (window.graphicsConfiguration ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration).device
        device.isWindowTranslucencySupported(java.awt.GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)
    }.getOrDefault(false)
}

/**
 * The video window: a native frame whose content is an [MpvCanvas] (mpv renders into it via `wid`), plus, unless the
 * engine runs with [app.ftbtv.desktop.mpv.MpvSettings.builtInControls], a **transparent, undecorated
 * Compose window owned by that frame** that tracks the canvas' screen bounds and hosts [overlay]. Compose can't draw
 * on top of a heavyweight native surface, so the controls live in their own (owned ⇒ always above, minimised with it,
 * no taskbar button) window.
 *
 * Call it from composition (it creates top-level windows, so anywhere inside `application {}` works); CompositionLocals
 * (theme, view models) flow into [overlay]. It owns the window's lifetime: leaving composition **releases [engine]**
 * (before the native window is destroyed) and disposes the frame. Create one engine per window.
 *
 * Input: everything goes to one place. Overlay mode: the overlay window takes focus whenever the frame is activated;
 * keys reach [onKeyEvent] after the overlay's focused children (bubbling), and a dispatcher forwards keys that land on
 * the frame anyway. F11 / Alt+Enter toggle fullscreen and Esc leaves it if [onKeyEvent] doesn't consume them;
 * double-click toggles fullscreen. Built-in mode: keys are forwarded to mpv (`keypress`), except q/Ctrl+W (→
 * [onCloseRequest]), f/F11 (→ [onFullscreenChange]), Esc (leave fullscreen) and screenshot keys (dropped); the OSC's
 * fullscreen button / double-click arrive through [MpvEngine.mpvFullscreen].
 *
 * @param fullscreen borderless fullscreen on the frame's monitor ([FullscreenController]).
 * @param onWindowCreated access to the frame (icons, minimum size, initial placement) before it is shown.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MpvVideoWindow(
    engine: MpvEngine,
    title: String,
    fullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    onCloseRequest: () -> Unit,
    onKeyEvent: (KeyEvent) -> Boolean = { false },
    hideControlsAfterMs: Long = MpvVideoWindowDefaults.HIDE_AFTER_MS,
    onWindowCreated: (JFrame) -> Unit = {},
    overlay: @Composable MpvOverlayScope.() -> Unit,
) {
    val builtIn = engine.settings.builtInControls
    val currentFullscreen by rememberUpdatedState(fullscreen)
    val currentOnFullscreen by rememberUpdatedState(onFullscreenChange)
    val currentOnClose by rememberUpdatedState(onCloseRequest)
    val currentOnKey by rememberUpdatedState(onKeyEvent)

    val scope = remember { MpvOverlayScope(toggle = { currentOnFullscreen(!currentFullscreen) }) }
    var overlayBounds by remember { mutableStateOf<Rectangle?>(null) }
    var overlayDialog by remember { mutableStateOf<ComposeDialog?>(null) }

    val frame = remember {
        JFrame(title).apply {
            defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
            background = java.awt.Color.BLACK
            contentPane.background = java.awt.Color.BLACK
            contentPane.layout = BorderLayout()
            setSize(MpvVideoWindowDefaults.WIDTH, MpvVideoWindowDefaults.HEIGHT)
            setLocationRelativeTo(null)
        }
    }
    val fullscreenController = remember(frame) { FullscreenController(frame) }

    DisposableEffect(frame) {
        var released = false
        fun releaseEngine() {
            if (!released) {
                released = true
                engine.release()
            }
        }
        val canvas = MpvCanvas(onWindowId = { engine.attachVideo(it) }, onBeforeDestroy = ::releaseEngine)
        frame.contentPane.add(canvas, BorderLayout.CENTER)

        fun track() {
            val showing = canvas.isShowing && (frame.extendedState and java.awt.Frame.ICONIFIED) == 0
            overlayBounds = if (showing) Rectangle(canvas.locationOnScreen, canvas.size) else null
        }
        val componentListener = object : ComponentAdapter() {
            override fun componentMoved(e: ComponentEvent?) = track()
            override fun componentResized(e: ComponentEvent?) = track()
            override fun componentShown(e: ComponentEvent?) = track()
            override fun componentHidden(e: ComponentEvent?) = track()
        }
        val windowListener = object : WindowAdapter() {
            override fun windowClosing(e: WindowEvent?) = currentOnClose()
            override fun windowStateChanged(e: WindowEvent?) = track()
            override fun windowIconified(e: WindowEvent?) = track()
            override fun windowDeiconified(e: WindowEvent?) = track()
            override fun windowOpened(e: WindowEvent?) = track()

            // Keyboard goes to one place: the overlay window, whenever the video frame is activated.
            override fun windowActivated(e: WindowEvent?) {
                val d = overlayDialog ?: return
                SwingUtilities.invokeLater { if (d.isShowing) d.toFront() }
            }
        }
        frame.addComponentListener(componentListener)
        canvas.addComponentListener(componentListener)
        frame.addWindowListener(windowListener)
        frame.addWindowStateListener(windowListener)

        // Keys that land on the frame itself (overlay not focused, or built-in mode).
        val dispatcher = KeyEventDispatcher { e ->
            val w = SwingUtilities.getWindowAncestor(e.component) ?: (e.component as? java.awt.Window)
            if (w !== frame) return@KeyEventDispatcher false
            if (builtIn) {
                val key = MpvKeys.fromAwt(e) ?: return@KeyEventDispatcher false
                when (MpvKeys.intercept(key)) {
                    MpvKeys.Intercept.Close -> currentOnClose()
                    MpvKeys.Intercept.ToggleFullscreen -> currentOnFullscreen(!currentFullscreen)
                    MpvKeys.Intercept.ExitFullscreen -> if (currentFullscreen) currentOnFullscreen(false) else engine.keypress(key)
                    MpvKeys.Intercept.Drop -> Unit
                    null -> engine.keypress(key)
                }
                true
            } else {
                val composeEvent = KeyEvent(e)
                if (e.id == java.awt.event.KeyEvent.KEY_PRESSED) scope.showControls()
                currentOnKey(composeEvent) || defaultKeys(composeEvent, currentFullscreen, currentOnFullscreen)
            }
        }
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher)

        onWindowCreated(frame)
        frame.isVisible = true

        onDispose {
            KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher)
            frame.removeWindowListener(windowListener)
            frame.removeWindowStateListener(windowListener)
            frame.removeComponentListener(componentListener)
            canvas.removeComponentListener(componentListener)
            releaseEngine()
            frame.dispose()
        }
    }

    LaunchedEffect(title) { frame.title = title }
    LaunchedEffect(fullscreen) {
        fullscreenController.set(fullscreen)
        scope.isFullscreen = fullscreen
        engine.syncFullscreen(fullscreen)
        scope.showControls()
    }

    if (builtIn) {
        // mpv's OSC button / double-click flips mpv's `fullscreen` property; mirror it onto the frame.
        LaunchedEffect(engine) {
            engine.mpvFullscreen.collect { want -> if (want != currentFullscreen) currentOnFullscreen(want) }
        }
        return
    }

    // Auto-hide controls + cursor.
    LaunchedEffect(scope.lastActivity, scope.held) {
        if (scope.held) return@LaunchedEffect
        delay(hideControlsAfterMs)
        scope.controlsVisible = false
    }

    // Per-pixel translucency is always there on Windows (layered windows); X11 needs a compositor. Without it the
    // overlay can't be see-through, so it becomes an opaque strip along the bottom of the video instead.
    val translucent = remember { MpvVideoWindowDefaults.translucencySupported(frame) }
    val bounds = overlayBounds?.let { b ->
        if (translucent) b else Rectangle(b.x, b.y + b.height - minOf(b.height, MpvVideoWindowDefaults.STRIP_HEIGHT), b.width, minOf(b.height, MpvVideoWindowDefaults.STRIP_HEIGHT))
    }
    DialogWindow(
        visible = bounds != null,
        onPreviewKeyEvent = { false },
        onKeyEvent = { e ->
            if (e.type == KeyEventType.KeyDown) scope.showControls()
            currentOnKey(e) || defaultKeys(e, currentFullscreen, currentOnFullscreen)
        },
        create = {
            ComposeDialog(frame, Dialog.ModalityType.MODELESS).apply {
                isUndecorated = true
                isTransparent = translucent
                if (!translucent) background = java.awt.Color(0x0A0A0F)
                isResizable = false
                focusableWindowState = true
                isAutoRequestFocus = true
                overlayDialog = this
            }
        },
        dispose = { d ->
            overlayDialog = null
            d.dispose()
        },
        update = { d -> bounds?.let { if (d.bounds != it) d.bounds = it } },
    ) {
        Box(
            Modifier.fillMaxSize()
                // Alpha 1/255: invisible, but makes every pixel of the transparent window hit-testable on Windows
                // (fully transparent pixels of a layered window are click-through, so mouse moves would be lost).
                .background(Color.Black.copy(alpha = 1f / 255f))
                .onPointerEvent(PointerEventType.Move) { scope.showControls() }
                .onPointerEvent(PointerEventType.Press) { scope.showControls() }
                .onPointerEvent(PointerEventType.Scroll) { scope.showControls() }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scope.toggleFullscreen() }) }
                .pointerHoverIcon(if (scope.controlsVisible) PointerIcon.Default else BlankPointer),
        ) {
            scope.overlay()
        }
    }
}

private fun defaultKeys(e: KeyEvent, fullscreen: Boolean, onFullscreenChange: (Boolean) -> Unit): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    return when {
        e.key == Key.F11 || (e.key == Key.Enter && e.isAltPressed) -> {
            onFullscreenChange(!fullscreen)
            true
        }
        e.key == Key.Escape && fullscreen -> {
            onFullscreenChange(false)
            true
        }
        else -> false
    }
}

private val BlankPointer: PointerIcon by lazy {
    PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "ftbtv-blank"))
}
