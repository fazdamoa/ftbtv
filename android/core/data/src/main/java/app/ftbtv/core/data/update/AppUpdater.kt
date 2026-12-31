package app.ftbtv.core.data.update

import app.ftbtv.core.data.net.CleartextBlockedException
import app.ftbtv.core.model.AppRelease
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** In-app update: where the download of a newer APK is up to. */
sealed interface UpdateProgress {
    data object Idle : UpdateProgress

    /** [fraction] 0..1, or null while the size isn't known. */
    data class Downloading(val release: AppRelease, val fraction: Float?) : UpdateProgress

    /** Downloaded and checked; installing opens the system installer (again, if it was cancelled). */
    data class Ready(val release: AppRelease) : UpdateProgress

    /**
     * [refused]: the file isn't what it should be, so it was deleted and trying again is unlikely to help. Offer the
     * project's own releases page then (`ProjectLinks.releases`), never an address from the server.
     */
    data class Failed(val release: AppRelease, val message: String, val refused: Boolean = false) : UpdateProgress
}

/** Hands a downloaded and verified file to the system installer. Returns false if nothing could open it. */
fun interface ApkLauncher {
    fun launch(apk: File): Boolean
}

/**
 * Downloads a release itself (so it works on TVs without a browser or download notifications), checks it, then opens the
 * system installer. Runs in the app scope, so the download carries on if you leave Settings. One download at a time.
 *
 * The server is not trusted: the file must have exactly the announced SHA-256 and pass [verifier]. Both are checked on
 * the file on disk, after the download and again immediately before each launch, so a file that changes in between is
 * never installed.
 */
class AppUpdater(
    private val dir: File,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val launcher: ApkLauncher,
    private val verifier: UpdateVerifier,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The name the file is verified and launched under. */
    private val fileName: (AppRelease) -> String = { "ftbtv-${it.versionCode}.apk" },
) {
    private val _state = MutableStateFlow<UpdateProgress>(UpdateProgress.Idle)
    val state: StateFlow<UpdateProgress> = _state.asStateFlow()
    private var job: Job? = null

    /** True while Settings is on screen: the installer opens by itself when a download finishes only then (never mid-film). */
    @Volatile
    var openWhenReady: Boolean = false

    /** Anything left from an earlier run was either installed or given up on. */
    private val cleanup = scope.launch(io) { dir.listFiles()?.forEach { it.delete() } }

    /** Download (unless already done) and install [release]. Ignored while a download is running. */
    fun install(release: AppRelease) {
        if (job?.isActive == true) return
        val ready = (_state.value as? UpdateProgress.Ready)?.release == release && apkFile(release).isFile
        if (!ready) _state.value = UpdateProgress.Downloading(release, null)
        job = scope.launch {
            try {
                if (!ready) {
                    cleanup.join()
                    withContext(io) {
                        if (!SHA256.matches(release.sha256)) throw UpdateRefusedException("The server didn't say how to check this update, so it wasn't installed.")
                        download(release)
                        check(release)
                    }
                    _state.value = UpdateProgress.Ready(release)
                    if (!openWhenReady) return@launch
                }
                withContext(io) { check(release) }
                if (!launcher.launch(apkFile(release))) {
                    _state.value = UpdateProgress.Failed(release, "Couldn't open the installer on this device")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val refused = e is UpdateRefusedException
                if (refused) withContext(io) { apkFile(release).delete() }
                _state.value = UpdateProgress.Failed(release, message(e), refused)
            }
        }
    }

    fun apkFile(release: AppRelease) = File(dir, fileName(release))

    /** Throws [UpdateRefusedException] unless the file on disk is the announced one and [verifier] accepts it. */
    private fun check(release: AppRelease) {
        val file = apkFile(release)
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != release.sha256.lowercase()) {
            throw UpdateRefusedException("The download doesn't match the announced checksum, so it wasn't installed.")
        }
        verifier.verify(file, release, actual)
    }

    private suspend fun download(release: AppRelease) {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val part = File(dir, fileName(release) + ".part")
        val url = release.url.toHttpUrlOrNull() ?: throw DownloadError("The server sent an address for the update that can't be used")
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw DownloadError("The server answered ${response.code}")
            val body = response.body ?: throw DownloadError("The server sent nothing")
            val total = body.contentLength().takeIf { it > 0 }
            if (total != null && total > MAX_BYTES) throw DownloadError(TOO_BIG)
            var done = 0L
            var shown = -1
            body.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        kotlin.coroutines.coroutineContext.ensureActive()
                        out.write(buf, 0, n)
                        done += n
                        if (done > MAX_BYTES) throw DownloadError(TOO_BIG)
                        val pct = total?.let { (done * 100 / it).toInt() } ?: -1
                        if (pct != shown) {
                            shown = pct
                            _state.value = UpdateProgress.Downloading(release, total?.let { done.toFloat() / it })
                        }
                    }
                }
            }
            if (total != null && done != total) throw DownloadError("The download was cut short")
        }
        if (!part.renameTo(apkFile(release))) throw DownloadError("Couldn't save the update")
    }

    private class DownloadError(message: String) : IOException(message)

    private fun message(e: Throwable): String = when (e) {
        is DownloadError, is UpdateRefusedException, is CleartextBlockedException -> e.message ?: "Download failed"
        is IOException -> "Download failed. Check the connection and try again"
        else -> "Download failed"
    }

    private companion object {
        val SHA256 = Regex("[0-9a-fA-F]{64}")

        /** Far above any real build; stops a server from filling the disk. */
        const val MAX_BYTES = 500L * 1024 * 1024
        const val TOO_BIG = "The update is too big to be real"
    }
}
