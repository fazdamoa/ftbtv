package app.ftbtv.core.data.auth

import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinCrypt
import java.util.Base64

/**
 * Protects the access/refresh tokens at rest (the desktop counterpart of Android's Keystore `SecretCipher`).
 * [protect] returns text safe to put in a file; [unprotect] returns null when it can't be read back (another Windows
 * user, a copied profile, a corrupt file), which signs the user out instead of crashing.
 */
interface TokenProtector {
    /** Stored in the token file so a file written by one protector is never fed to another. */
    val scheme: String
    fun protect(plain: String): String
    fun unprotect(stored: String): String?

    companion object {
        /** DPAPI on Windows; elsewhere (dev/tests) plain text in a 600-permission file. */
        fun default(windows: Boolean): TokenProtector = if (windows) DpapiTokenProtector() else PlainTokenProtector
    }
}

/**
 * Windows DPAPI (`CryptProtectData`, current-user scope): only this Windows account on this PC can decrypt. Output is
 * base64. [entropy] is extra app-specific salt so other apps of the same user can't trivially decrypt via DPAPI.
 */
class DpapiTokenProtector(private val entropy: ByteArray = "ftbtv-tokens-v1".toByteArray()) : TokenProtector {
    override val scheme = "dpapi"

    override fun protect(plain: String): String {
        val out = Crypt32Util.cryptProtectData(plain.toByteArray(Charsets.UTF_8), entropy, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, "ftbtv", null)
        return Base64.getEncoder().encodeToString(out)
    }

    override fun unprotect(stored: String): String? = try {
        val bytes = Base64.getDecoder().decode(stored)
        String(Crypt32Util.cryptUnprotectData(bytes, entropy, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, null), Charsets.UTF_8)
    } catch (_: Throwable) { // Win32Exception, IllegalArgumentException, UnsatisfiedLinkError
        null
    }
}

/** Dev/test only (non-Windows): the token file itself is owner-only (600). */
object PlainTokenProtector : TokenProtector {
    override val scheme = "plain"
    override fun protect(plain: String) = plain
    override fun unprotect(stored: String) = stored
}
