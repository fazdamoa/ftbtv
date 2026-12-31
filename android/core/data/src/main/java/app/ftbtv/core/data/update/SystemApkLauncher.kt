package app.ftbtv.core.data.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Opens the system package installer on a downloaded APK (shared through a FileProvider). The installer asks to
 * allow "install unknown apps" for ftbtv the first time, then shows its usual Install → Open screens, so the new
 * version can be opened straight away even though this process is replaced.
 */
class SystemApkLauncher(context: Context) : ApkLauncher {
    private val app = context.applicationContext

    override fun launch(apk: File): Boolean {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        @Suppress("DEPRECATION") // ACTION_INSTALL_PACKAGE still works and, unlike ACTION_VIEW, only the installer takes it
        val intents = listOf(
            Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri).putExtra(Intent.EXTRA_RETURN_RESULT, false),
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME),
        )
        return intents.any { intent ->
            try {
                app.startActivity(intent.addFlags(flags))
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
    }

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"

        fun updatesDir(context: Context) = File(context.cacheDir, "updates")
    }
}
