package app.ftbtv.core.data.update

import app.ftbtv.core.model.AppRelease
import java.io.File
import java.io.IOException

/** The update must not be installed. [message] is ready to show. */
class UpdateRefusedException(message: String) : IOException(message)

/**
 * Decides whether a downloaded update really comes from whoever published this app. The app connects to any server
 * somebody types in, so nothing the server says (address, version, checksum) is proof of that. Implementations check
 * something the server can't make up: the package's signing certificate on Android, a signature made with the
 * publisher's key on Windows.
 */
fun interface UpdateVerifier {
    /**
     * Returns normally only if [file] may be installed; otherwise throws [UpdateRefusedException].
     *
     * [sha256] is the hash of [file] as it is on disk now (64 lowercase hex digits). [AppUpdater] has already compared it
     * with [AppRelease.sha256]. It must also refuse a version that isn't newer than the installed one. Blocking; called
     * on an I/O thread, once after the download and again right before every launch of the installer.
     */
    fun verify(file: File, release: AppRelease, sha256: String)
}
