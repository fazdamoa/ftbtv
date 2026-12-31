package app.ftbtv.core.data

import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ftbtv.core.data.update.ApkUpdateVerifier
import app.ftbtv.core.data.update.UpdateRefusedException
import app.ftbtv.core.model.AppRelease
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.File

/** What a hostile server could offer as an "update". The package manager is Robolectric's; the facts it reports are set here. */
@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
class ApkUpdateVerifierTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val packages = shadowOf(context.packageManager)
    private val ours = Signature("aa01")
    private val theirs = Signature("bb02")
    private lateinit var apk: File

    private fun info(name: String, version: Int, vararg signers: Signature) = PackageInfo().apply {
        packageName = name
        versionCode = version
        signatures = arrayOf(*signers)
        signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(*signers)) }
    }

    @Before fun installVersion5() {
        packages.installPackage(info(context.packageName, 5, ours))
        apk = tmp.newFile("update.apk")
    }

    private fun verify(candidate: PackageInfo?, announced: Int = 6) {
        if (candidate != null) packages.setPackageArchiveInfo(apk.absolutePath, candidate)
        ApkUpdateVerifier(context).verify(apk, AppRelease(announced, "1.1.0", "https://media.example.com/a.apk", "0".repeat(64)), "0".repeat(64))
    }

    private fun refused(why: String, candidate: PackageInfo?, announced: Int = 6) {
        val e = assertThrows(UpdateRefusedException::class.java) { verify(candidate, announced) }
        assertTrue(e.message, e.message!!.contains(why))
    }

    @Test fun sameApp_newer_sameSigner_isAccepted() = verify(info(context.packageName, 6, ours))
    @Test fun anotherPackage_isRefused() = refused("different app (com.evil.app)", info("com.evil.app", 6, ours))
    @Test fun anotherSigner_isRefused() = refused("signed by someone else", info(context.packageName, 6, theirs))
    @Test fun extraSigner_isRefused() = refused("signed by someone else", info(context.packageName, 6, ours, theirs))
    @Test fun unsigned_isRefused() = refused("signed by someone else", info(context.packageName, 6))
    @Test fun sameVersion_isRefused() = refused("isn't newer", info(context.packageName, 5, ours), announced = 5)
    @Test fun olderVersion_announcedAsNewer_isRefused() = refused("isn't newer", info(context.packageName, 4, ours), announced = 9)
    @Test fun otherVersionThanAnnounced_isRefused() = refused("isn't the version", info(context.packageName, 6, ours), announced = 7)
    @Test fun notAnApk_isRefused() = refused("isn't a valid app", null)
}
