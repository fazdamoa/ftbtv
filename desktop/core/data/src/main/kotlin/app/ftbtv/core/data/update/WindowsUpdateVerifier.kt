package app.ftbtv.core.data.update

import app.ftbtv.core.model.AppRelease
import java.io.File
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Accepts an installer only with the publisher's Ed25519 signature over its version and SHA-256. The public key is
 * compiled in ([publicKey], base64 X.509; `ftbtv.updateKey` in app/build.gradle.kts), so the server the app is connected
 * to can pass a real update on, but can't make one, and can't offer an old one as new.
 *
 * The signed text is [message]; builder/build.sh makes the signature.
 */
class WindowsUpdateVerifier(publicKey: String, private val installedVersion: Int) : UpdateVerifier {
    private val key: PublicKey? = runCatching {
        KeyFactory.getInstance(ALGORITHM).generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKey.trim())))
    }.getOrNull()

    /** False when this build has no (usable) key: it then never installs an update itself. */
    val canVerify: Boolean get() = key != null

    /** Hash of the last file that passed, for [isStillVerified]. */
    @Volatile private var accepted: String? = null

    override fun verify(file: File, release: AppRelease, sha256: String) {
        accepted = null
        val key = key ?: throw UpdateRefusedException(NO_KEY)
        val text = release.signature?.trim()
        if (text.isNullOrEmpty()) throw UpdateRefusedException(NOT_SIGNED)
        val bytes = runCatching { Base64.getDecoder().decode(text) }.getOrNull()
        val genuine = bytes != null && runCatching {
            Signature.getInstance(ALGORITHM).run {
                initVerify(key)
                update(message(release.versionCode, sha256))
                verify(bytes)
            }
        }.getOrDefault(false)
        if (!genuine) throw UpdateRefusedException(NOT_GENUINE)
        // Checked after the signature, which covers the version: an old installer can't be passed off as a new one.
        if (release.versionCode <= installedVersion) throw UpdateRefusedException(NOT_NEWER)
        accepted = sha256
    }

    /** Whether [file] is, right now, the one that last passed [verify]. */
    fun isStillVerified(file: File): Boolean {
        val expected = accepted ?: return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == expected
    }

    companion object {
        private const val ALGORITHM = "Ed25519"
        const val NO_KEY = "This build can't check updates, so it doesn't install them. Get the new version from the page you downloaded ftbtv from."
        const val NOT_SIGNED = "This update isn't signed, so ftbtv doesn't install it."
        const val NOT_GENUINE = "This update wasn't made by the publisher of this app, so it wasn't installed."
        const val NOT_NEWER = "This update isn't newer than the installed version, so it wasn't installed."

        /** The exact bytes that are signed. The first line keeps signatures for other purposes or formats apart. */
        fun message(versionCode: Int, sha256: String): ByteArray =
            "ftbtv-update-v1\nwindows\n$versionCode\n$sha256\n".toByteArray(Charsets.UTF_8)
    }
}
