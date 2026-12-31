package app.ftbtv.core.data.update

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Shell32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinUser
import java.io.Closeable
import java.io.File

/**
 * Desktop counterpart of Android's SystemApkLauncher. The shared [AppUpdater] downloads the installer (as
 * `ftbtv-setup-<code>.exe`) and has it verified; this starts that same file as `"<installer>" /S /RELAUNCH` (silent
 * install, then start ftbtv again; the installer waits for / closes this app) and calls [onLaunched], which should quit
 * the app.
 *
 * The file is locked against changes first, checked once more with [stillVerified], and only unlocked after Windows has
 * started it, so there is no moment in which it could be swapped.
 *
 * Started with ShellExecute (not CreateProcess), so the installer isn't tied to this process. Returns false (AppUpdater
 * then shows "Couldn't open the installer") off Windows or if it couldn't start; throws [UpdateRefusedException] if the
 * file isn't the verified one any more.
 */
class WindowsInstallerLauncher(
    private val windows: Boolean,
    private val stillVerified: (File) -> Boolean,
    private val onLaunched: () -> Unit,
    private val lock: (File) -> Closeable? = ::lockForReading,
    private val start: (exe: File, args: String) -> Boolean = ::shellExecute,
) : ApkLauncher {

    override fun launch(apk: File): Boolean {
        if (!windows || !apk.isFile) return false
        val exe = apk.absoluteFile
        val started = (lock(exe) ?: return false).use {
            if (!stillVerified(exe)) throw UpdateRefusedException("The update changed after it was checked, so it wasn't installed.")
            runCatching { start(exe, ARGS) }.getOrDefault(false)
        }
        if (started) onLaunched()
        return started
    }

    companion object {
        const val ARGS = "/S /RELAUNCH"

        /** Opens [file] so that others can read and run it, but not write, rename, replace or delete it. Null if that fails. */
        private fun lockForReading(file: File): Closeable? {
            val h = Kernel32.INSTANCE.CreateFile(file.path, WinNT.GENERIC_READ, WinNT.FILE_SHARE_READ, null, WinNT.OPEN_EXISTING, 0, null)
            if (h == null || h == WinBase.INVALID_HANDLE_VALUE) return null
            return Closeable { Kernel32.INSTANCE.CloseHandle(h) }
        }

        private fun shellExecute(exe: File, args: String): Boolean = try {
            val h = Shell32.INSTANCE.ShellExecute(null, "open", exe.path, args, exe.parentFile.path, WinUser.SW_SHOWNORMAL)
            // ShellExecute returns a pseudo-HINSTANCE (INT_PTR): > 32 means success.
            h.toLong() > 32
        } catch (_: Throwable) {
            false
        }
    }
}
