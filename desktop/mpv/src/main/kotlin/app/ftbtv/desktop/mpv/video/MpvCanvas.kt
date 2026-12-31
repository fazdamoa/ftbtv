package app.ftbtv.desktop.mpv.video

import com.sun.jna.Native
import java.awt.Canvas
import java.awt.Color
import java.awt.Graphics
import javax.swing.SwingUtilities

/**
 * The heavyweight AWT surface mpv draws into (its native window id becomes mpv's `wid`: the HWND on Windows, the X11
 * window on Linux). mpv creates a child window inside it and keeps it sized to it.
 *
 * Never paint: mpv owns the pixels. Set `-Dsun.awt.noerasebackground=true` in the app so AWT doesn't flash the
 * background over the video on resize.
 *
 * [onWindowId] is called once, on the EDT, after the native window exists. [onBeforeDestroy] runs (on the EDT) right
 * before the native window goes away: the engine must be released by then (mpv would otherwise draw into a dead window).
 */
class MpvCanvas(
    private val onWindowId: (Long) -> Unit,
    private val onBeforeDestroy: () -> Unit,
) : Canvas() {
    private var reported = false

    init {
        background = Color.BLACK
        isFocusable = false
        ignoreRepaint = true
    }

    override fun addNotify() {
        super.addNotify()
        // JAWT (inside getComponentID) wants a fully realised peer: ask after addNotify has returned.
        SwingUtilities.invokeLater {
            if (!reported && isDisplayable) {
                reported = true
                onWindowId(Native.getComponentID(this))
            }
        }
    }

    override fun removeNotify() {
        onBeforeDestroy()
        super.removeNotify()
    }

    override fun paint(g: Graphics?) = Unit

    override fun update(g: Graphics?) = Unit
}
