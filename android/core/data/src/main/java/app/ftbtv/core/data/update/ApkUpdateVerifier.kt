package app.ftbtv.core.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import app.ftbtv.core.model.AppRelease
import java.io.File
import java.security.MessageDigest

/**
 * Accepts an APK only if it is this very app (package name), newer than the installed version, and signed with the same
 * certificate(s). Android's installer would refuse a differently signed update of this package too, but it would happily
 * install a different package, so the check has to happen before the installer opens.
 */
class ApkUpdateVerifier(context: Context) : UpdateVerifier {
    private val packageManager = context.packageManager
    private val packageName = context.packageName

    override fun verify(file: File, release: AppRelease, sha256: String) {
        val installed = facts(packageManager.getPackageInfo(packageName, FLAGS))
        val candidate = packageManager.getPackageArchiveInfo(file.absolutePath, FLAGS)?.let(::facts)
        problemWith(installed, candidate, release.versionCode)?.let { throw UpdateRefusedException(it) }
    }

    /** What matters about a package. [signers]: SHA-256 of each signing certificate. */
    data class Facts(val packageName: String, val versionCode: Long, val signers: Set<String>)

    companion object {
        // Both: Android 9 fills only the older field for APK files.
        @Suppress("DEPRECATION")
        private val FLAGS = PackageManager.GET_SIGNATURES or
            if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0

        internal fun facts(info: PackageInfo): Facts {
            @Suppress("DEPRECATION")
            val certificates = (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else null) ?: info.signatures
            @Suppress("DEPRECATION")
            val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            return Facts(
                info.packageName, version,
                certificates.orEmpty().filterNotNull().map { cert ->
                    MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) }
                }.toSet(),
            )
        }

        /** Why [candidate] can't be installed over [installed], or null if it can. */
        internal fun problemWith(installed: Facts, candidate: Facts?, announcedVersion: Int): String? = when {
            candidate == null -> "The download isn't a valid app, so it wasn't installed."
            candidate.packageName != installed.packageName -> "The download is a different app (${candidate.packageName}), so it wasn't installed."
            candidate.signers.isEmpty() || candidate.signers != installed.signers ->
                "The update is signed by someone else than the app you have, so it wasn't installed."
            candidate.versionCode <= installed.versionCode -> "The download isn't newer than the version you have, so it wasn't installed."
            candidate.versionCode != announcedVersion.toLong() -> "The download isn't the version the server announced, so it wasn't installed."
            else -> null
        }
    }
}
