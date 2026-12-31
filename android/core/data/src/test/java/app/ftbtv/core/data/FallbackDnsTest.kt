package app.ftbtv.core.data

import app.ftbtv.core.data.net.FallbackDns
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class FallbackDnsTest {
    private val ip = InetAddress.getByName("203.0.113.7")
    private fun dns(f: (String) -> List<InetAddress>) = object : Dns {
        override fun lookup(hostname: String) = f(hostname)
    }
    private val fails = dns { throw UnknownHostException("nxdomain $it") }
    private val works = dns { listOf(ip) }
    private val explodes = dns { throw IllegalStateException("doh down") }

    @Test fun systemAnswerWins() = assertEquals(listOf(ip), FallbackDns(works, listOf(fails)).lookup("media.example.com"))
    @Test fun fallsBackWhenSystemFails() = assertEquals(listOf(ip), FallbackDns(fails, listOf(explodes, works)).lookup("media.example.com"))
    @Test fun throwsUnknownHostWhenAllFail() {
        assertThrows(UnknownHostException::class.java) { FallbackDns(fails, listOf(fails, explodes)).lookup("media.example.com") }
    }

    @Test fun localNamesNeverReachAPublicResolver() {
        for (name in listOf("nas", "media.local")) {
            assertThrows(UnknownHostException::class.java) { FallbackDns(fails, listOf(works)).lookup(name) }
        }
    }
}
