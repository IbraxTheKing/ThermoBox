package ax.ibr.thermobox.restserver.net

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetAddress

class TrustedProxiesTest {

    private fun ip(a: String) = InetAddress.getByName(a)
    private val proxies = TrustedProxies.fromEnvironment(mapOf("THERMOBOX_TRUSTED_PROXIES" to "172.18.0.0/16, 10.0.0.5,fd00:1::/32"))
    private fun client(peer: String, vararg xff: String) = proxies.client(ip(peer), emptyList(), xff.toList()).hostAddress

    @Test
    fun `networks`() {
        assertTrue(proxies.trusts(ip("172.18.255.1")))
        assertFalse(proxies.trusts(ip("172.19.0.1")))
        assertTrue(proxies.trusts(ip("10.0.0.5")))
        assertFalse(proxies.trusts(ip("10.0.0.6")))
        assertTrue(proxies.trusts(ip("fd00:1:5::1")))
        assertTrue(proxies.trusts(ip("127.0.0.1")))
        assertFalse(TrustedProxies.fromEnvironment(emptyMap()).trusts(ip("192.168.1.1")))
        for (bad in listOf("nginx", "10.0.0.0/33", "10.0.0.0/x", "*")) {
            assertThrows(IllegalStateException::class.java) { TrustedProxies.fromEnvironment(mapOf("THERMOBOX_TRUSTED_PROXIES" to bad)) }
        }
    }

    @Test
    fun `a client does not choose its address`() {
        // Not a proxy: what it says is not looked at
        assertEquals("192.168.1.50", client("192.168.1.50", "1.2.3.4"))
        // The proxy adds the real one at the end; what is before is the client's word
        assertEquals("192.168.1.50", client("172.18.0.2", "1.2.3.4, 192.168.1.50"))
        assertEquals("192.168.1.50", client("172.18.0.2", "1.2.3.4", "192.168.1.50"))
        // Two proxies in a row
        assertEquals("203.0.113.9", client("172.18.0.2", "9.9.9.9, 203.0.113.9:4711, 10.0.0.5"))
        // Nothing readable: the proxy itself
        assertEquals("172.18.0.2", client("172.18.0.2", "localhost"))
        assertEquals("172.18.0.2", client("172.18.0.2"))
    }

    @Test
    fun `the standard header`() {
        fun f(v: String) = proxies.client(ip("10.0.0.5"), listOf(v), listOf("9.9.9.9")).hostAddress
        assertEquals("203.0.113.9", f("for=1.1.1.1, For=\"203.0.113.9:80\";proto=https"))
        assertEquals("2001:db8:0:0:0:0:0:1", f("for=\"[2001:db8::1]:4711\""))
        assertEquals("10.0.0.5", f("for=_hidden"))
    }
}
