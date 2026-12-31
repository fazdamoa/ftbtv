package app.ftbtv.core.data

import app.ftbtv.core.data.net.AddressResult
import app.ftbtv.core.data.net.ServerAddress
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressTest {
    private fun valid(typed: String) = when (val r = ServerAddress.parse(typed)) {
        is AddressResult.Valid -> r.url
        is AddressResult.Invalid -> throw AssertionError("\"$typed\" was refused: ${r.message}")
    }

    private fun refused(typed: String) = when (val r = ServerAddress.parse(typed)) {
        is AddressResult.Valid -> throw AssertionError("\"$typed\" was accepted as ${r.url}")
        is AddressResult.Invalid -> r.message
    }

    @Test fun assumesHttps_andTidiesUp() {
        for (typed in listOf(
            "media.example.com", " media.example.com ", "https://media.example.com/", "HTTPS://Media.Example.COM", "media.example.com///",
            "https://media.example.com/link?code=ABCD-1234", "media.example.com/get#x", "media.example.com:443", "media.example.com.",
        )) assertEquals(typed, "https://media.example.com", valid(typed))
        assertEquals("https://media.example.com:8443", valid("media.example.com:8443/"))
        assertEquals("https://nas", valid("nas"))
        assertEquals("https://192.168.1.10:8000", valid("192.168.1.10:8000"))
        assertEquals("https://xn--bcher-kva.example", valid("bücher.example"))
    }

    @Test fun httpIsForLocalAddressesOnly() {
        assertEquals("http://192.168.1.10:8000", valid("http://192.168.1.10:8000/"))
        assertEquals("http://nas:8000", valid("http://NAS:8000"))
        assertEquals("http://media.local", valid("http://media.local:80"))
        assertEquals("http://[fd00::1]:8000", valid("http://[fd00::1]:8000"))
        assertEquals("https://[fd00::1]", valid("fd00::1"))
        for (typed in listOf("http://media.example.com", "http://8.8.8.8", "http://media.local.example.com", "http://134744072")) {
            assertTrue(refused(typed), refused(typed).contains("own network"))
        }
    }

    @Test fun refusalsExplainThemselves() {
        assertTrue(refused("").contains("Enter your server"))
        assertTrue(refused("   ").contains("Enter your server"))
        assertTrue(refused("media example com").contains("spaces"))
        assertTrue(refused("ftp://media.example.com").contains("https://"))
        assertTrue(refused("alex@example.com").contains("email"))
        assertTrue(refused("https://alex:secret@example.com").contains("user name"))
        for (typed in listOf("https://", "/link", "media..example.com", "media.example.com:99999", "media.example.com:abc", "media,example,com", "%", "-")) {
            assertTrue(typed, refused(typed).isNotBlank())
        }
    }

    @Test fun localHosts() {
        for (h in listOf(
            "localhost", "app.localhost", "nas", "NAS", "media.local", "127.0.0.1", "10.0.2.2", "172.16.0.1", "172.31.255.255", "192.168.0.1",
            "169.254.1.1", "100.64.0.1", "100.127.255.254", "::1", "[::1]", "fe80::1", "fd12:3456::1",
        )) assertTrue(h, ServerAddress.isLocalHost(h))
        for (h in listOf(
            "", "media.example.com", "8.8.8.8", "172.15.0.1", "172.32.0.1", "192.169.0.1", "100.63.0.1", "100.128.0.1", "11.0.0.1",
            "010.0.0.1", "10.0.0.256", "10.0.0.1.example.com", "192.168.1", "2130706433", "0x7f000001", "2001:db8::1", "::ffff:808:808", "evil.localhost.example.com",
        )) assertFalse(h, ServerAddress.isLocalHost(h))
    }

    @Test fun ipv4MappedIpv6IsJudgedAsIpv4() {
        assertFalse(ServerAddress.isAllowed("http://[::ffff:8.8.8.8]/".toHttpUrl()))
        assertTrue(ServerAddress.isAllowed("http://[::ffff:192.168.1.1]/".toHttpUrl()))
    }

    @Test fun webUrl_isAllAServerMayPointAt() {
        assertEquals("https://cdn.example.com/s/a.b-c_d?x=1", ServerAddress.webUrl("https://cdn.example.com/s/a.b-c_d?x=1"))
        assertEquals("http://192.168.1.10:8000/s/x", ServerAddress.webUrl("http://192.168.1.10:8000/s/x"))
        for (bad in listOf(
            null, "", "/s/x", "file:///data/data/app.ftbtv/files/downloads.json", "FILE:///etc/passwd", "content://sms/inbox", "data:text/plain,x",
            "intent://x#Intent;end", "\\\\host\\share\\a.mkv", "//host/share", "smb://host/a", "rtsp://host/a", "edl://x", "http://cdn.example.com/a", "javascript:alert(1)",
        )) assertEquals(bad, null, ServerAddress.webUrl(bad))
    }

    @Test fun projectLinks_httpsOnly() {
        assertEquals("https://example.com/ftbtv/releases", ProjectLinks("https://example.com/ftbtv/").releases)
        for (bad in listOf("", "http://example.com/ftbtv", "javascript:x", "example.com")) assertEquals(null, ProjectLinks(bad).repo)
    }

    @Test fun display() {
        assertEquals("media.example.com", ServerAddress.display("https://media.example.com/"))
        assertEquals("http://192.168.1.10:8000", ServerAddress.display("http://192.168.1.10:8000"))
    }

    @Test fun bakedInAddressIsNormalised_andNonsenseMeansNone() {
        fun baked(url: String) = BuildInfo("app.ftbtv", 1, "1.0.0", false, url).defaultServerUrl
        assertEquals("https://media.example.com", baked("media.example.com/"))
        assertEquals("", baked(""))
        assertEquals("", baked("http://media.example.com"))
    }
}
