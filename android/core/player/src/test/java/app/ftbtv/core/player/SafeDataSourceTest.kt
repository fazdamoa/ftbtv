package app.ftbtv.core.player

import app.ftbtv.core.player.SafeDataSource.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SafeDataSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun networkAndDataAllowed() {
        assertEquals(Kind.Network, SafeDataSource.kindOf("https"))
        assertEquals(Kind.Network, SafeDataSource.kindOf("HTTP"))
        assertEquals(Kind.Data, SafeDataSource.kindOf("data"))
        assertEquals(Kind.File, SafeDataSource.kindOf("file"))
    }

    @Test fun otherLocalSchemesBlocked() {
        for (s in listOf("content", "asset", "rawresource", "android.resource", "rtmp", "udp", null)) {
            assertEquals("scheme $s", Kind.Blocked, SafeDataSource.kindOf(s))
        }
    }

    @Test fun filesOnlyInsideTheDownloadsDir() {
        val root = tmp.newFolder("Movies")
        val inside = File(root, "m603-v1.mkv").apply { writeText("x") }
        val outside = tmp.newFile("secrets.xml")
        assertTrue(SafeDataSource.isInside(inside.path, root))
        assertFalse(SafeDataSource.isInside(outside.path, root))
        assertFalse(SafeDataSource.isInside("${root.path}/../secrets.xml", root))
        assertFalse(SafeDataSource.isInside(root.path, root))
        assertFalse(SafeDataSource.isInside(inside.path, null))
        assertFalse(SafeDataSource.isInside(null, root))
        val link = File(root, "link.mkv")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertFalse("symlink out of the dir", SafeDataSource.isInside(link.path, root))
    }
}
