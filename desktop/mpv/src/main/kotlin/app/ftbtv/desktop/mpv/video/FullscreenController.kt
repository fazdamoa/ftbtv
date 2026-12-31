package app.ftbtv.desktop.mpv.video

import app.ftbtv.desktop.mpv.binding.LibMpvLoader
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.awt.Frame
import java.awt.Rectangle

/**
 * Borderless fullscreen for a *displayable* frame without recreating its native peer (which would destroy the
 * canvas mpv draws into, so `setUndecorated` and moving the canvas to another window are not options).
 *
 * Windows: the vlcj approach. Strip WS_CAPTION/WS_THICKFRAME (+ edge ex-styles) from the frame's HWND and
 * SetWindowPos it over the monitor it's on; restore the saved styles/rect (or maximised state) on exit. The shell treats a
 * borderless window covering its monitor as fullscreen and hides the taskbar while it (or its owned overlay) is active.
 * Elsewhere (Linux dev): maximise, which is enough to work on the UI.
 */
class FullscreenController(private val frame: Frame) {
    var isFullscreen = false
        private set

    private var savedStyle = 0
    private var savedExStyle = 0
    private var savedRect: WinDef.RECT? = null
    private var savedMaximized = false
    private var savedBounds: Rectangle? = null
    private var savedState = Frame.NORMAL

    fun set(fullscreen: Boolean) {
        if (fullscreen == isFullscreen || !frame.isDisplayable) return
        if (LibMpvLoader.isWindows) {
            runCatching { if (fullscreen) enterWindows() else exitWindows() }
                .onFailure { if (fullscreen) enterPortable() else exitPortable() }
        } else {
            if (fullscreen) enterPortable() else exitPortable()
        }
        isFullscreen = fullscreen
        frame.validate()
    }

    private fun hwnd() = WinDef.HWND(Native.getWindowPointer(frame))

    private fun enterWindows() {
        val u = User32.INSTANCE
        val hwnd = hwnd()
        savedMaximized = (frame.extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH
        if (savedMaximized) frame.extendedState = Frame.NORMAL
        savedStyle = u.GetWindowLong(hwnd, WinUser.GWL_STYLE)
        savedExStyle = u.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
        savedRect = WinDef.RECT().also { u.GetWindowRect(hwnd, it) }
        u.SetWindowLong(hwnd, WinUser.GWL_STYLE, savedStyle and (WS_CAPTION or WS_THICKFRAME).inv())
        u.SetWindowLong(
            hwnd, WinUser.GWL_EXSTYLE,
            savedExStyle and (WS_EX_DLGMODALFRAME or WS_EX_WINDOWEDGE or WS_EX_CLIENTEDGE or WS_EX_STATICEDGE).inv(),
        )
        val info = WinUser.MONITORINFO()
        u.GetMonitorInfo(u.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST), info)
        val r = info.rcMonitor
        u.SetWindowPos(hwnd, null, r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED)
    }

    private fun exitWindows() {
        val u = User32.INSTANCE
        val hwnd = hwnd()
        u.SetWindowLong(hwnd, WinUser.GWL_STYLE, savedStyle)
        u.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, savedExStyle)
        val r = savedRect
        if (r != null) {
            u.SetWindowPos(hwnd, null, r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED)
        }
        if (savedMaximized) frame.extendedState = Frame.MAXIMIZED_BOTH
    }

    private fun enterPortable() {
        savedBounds = frame.bounds
        savedState = frame.extendedState
        frame.extendedState = Frame.MAXIMIZED_BOTH
    }

    private fun exitPortable() {
        frame.extendedState = savedState
        savedBounds?.let { frame.bounds = it }
    }

    private companion object {
        const val WS_CAPTION = 0x00C00000
        const val WS_THICKFRAME = 0x00040000
        const val WS_EX_DLGMODALFRAME = 0x00000001
        const val WS_EX_WINDOWEDGE = 0x00000100
        const val WS_EX_CLIENTEDGE = 0x00000200
        const val WS_EX_STATICEDGE = 0x00020000
        const val SWP_NOZORDER = 0x0004
        const val SWP_NOACTIVATE = 0x0010
        const val SWP_FRAMECHANGED = 0x0020
    }
}
