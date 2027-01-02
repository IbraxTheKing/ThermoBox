package ax.ibr.thermobox.restserver.net

import ax.ibr.thermobox.business.alerts.SafeUrl
import ax.ibr.thermobox.business.net.AnswerTooLargeException
import ax.ibr.thermobox.business.net.PinnedHttps
import ax.ibr.thermobox.business.plugins.PluginHttp
import ax.ibr.thermobox.restserver.tls.SelfSignedCertificate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.security.KeyStore
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory

/** The requests of the plugins and of the webhooks: to the address that was checked, and no other. */
class PinnedHttpsTest {

    private val certificate = SelfSignedCertificate.generate(setOf("site.example.org"))
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var answer: String = ""
    @Volatile private var hang = false

    private val server: SSLServerSocket = run {
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null); setKeyEntry("k", certificate.keyPair.private, CharArray(0), arrayOf(certificate.certificate))
        }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }.serverSocketFactory
            .createServerSocket(0, 50, InetAddress.getLoopbackAddress()) as SSLServerSocket
    }

    init {
        Thread({
            while (!server.isClosed) runCatching {
                server.accept().use { s ->
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(s.getInputStream().read().also { check(it >= 0) }.toChar())
                    asked += head.toString()
                    if (hang) Thread.sleep(5000)
                    s.getOutputStream().write(answer.toByteArray(Charsets.ISO_8859_1))
                    s.getOutputStream().flush()
                }
            }
        }, "test-site").apply { isDaemon = true }.start()
    }

    @AfterEach
    fun close() = server.close()

    private val trusting = {
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("c", certificate.certificate) }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }.socketFactory
    }
    private val here = listOf(InetAddress.getLoopbackAddress())
    private val uri = URI("https://site.example.org:${server.localPort}/a?b=1")

    private fun client(allowed: (InetAddress) -> Boolean = { true }, resolve: (String) -> List<InetAddress> = { here }) = PinnedHttps(allowed, resolve, trusting)

    private fun get(c: PinnedHttps = client(), max: Int = 1000, truncate: Boolean = false, timeout: Duration = Duration.ofSeconds(4), to: URI = uri) =
        c.send("GET", to, mapOf("X-A" to "1"), null, timeout, max, truncate)

    @Test
    fun `the three ways an answer ends`() {
        answer = "HTTP/1.1 200 OK\r\nContent-Length: 5\r\nX-Site: yes\r\n\r\nhelloIGNORED"
        val a = get()
        assertEquals("200 hello yes", "${a.status} ${String(a.body)} ${a.header("x-site")}")
        assertTrue(asked.single().startsWith("GET /a?b=1 HTTP/1.1\r\nHost: site.example.org:${server.localPort}\r\nX-A: 1\r\n"))
        answer = "HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 201 Created\r\nTransfer-Encoding: chunked\r\n\r\n3;x=y\r\nabc\r\n2\r\nde\r\n0\r\n\r\n"
        assertEquals("abcde", String(get().body))
        answer = "HTTP/1.0 404 Not Found\r\n\r\nto the end"
        assertEquals("404 to the end", get().let { "${it.status} ${String(it.body)}" })
    }

    @Test
    fun `an answer cut, too large or endless`() {
        answer = "HTTP/1.1 200 OK\r\nContent-Length: 50\r\n\r\nhello"
        assertThrows(IOException::class.java) { get() }
        answer = "HTTP/1.1 200 OK\r\n\r\n" + "x".repeat(2000)
        assertThrows(AnswerTooLargeException::class.java) { get() }
        assertEquals(1000, get(truncate = true).body.size)
        answer = "not http at all\r\n\r\n"
        assertThrows(IOException::class.java) { get() }
        hang = true
        val start = System.nanoTime()
        assertThrows(IOException::class.java) { get(timeout = Duration.ofMillis(600)) }
        assertTrue(System.nanoTime() - start < 3_000_000_000L)
    }

    @Test
    fun `a redirection is given back, not followed`() {
        answer = "HTTP/1.1 302 Found\r\nLocation: https://127.0.0.1/admin\r\nContent-Length: 0\r\n\r\n"
        assertEquals(302, get().status)
        assertEquals(1, asked.size)
    }

    @Test
    fun `DNS rebinding - the name that changes leads nowhere else`() {
        answer = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
        // Public when it is checked, this machine right after
        val lookups = AtomicInteger()
        val rebinding = { _: String -> if (lookups.getAndIncrement() == 0) listOf(InetAddress.getByName("203.0.113.7")) else here }
        assertEquals("site.example.org", SafeUrl.check("https://site.example.org/", false, rebinding).host)
        val refused = assertThrows(IllegalArgumentException::class.java) { get(client(SafeUrl::public, rebinding)) }
        assertTrue(refused.message!!.contains("private or local"))
        // One bad address among good ones, too
        assertThrows(IllegalArgumentException::class.java) { get(client(SafeUrl::public) { listOf(InetAddress.getByName("203.0.113.7")) + here }) }
        assertTrue(asked.isEmpty(), "nothing reached the local server")
        // One lookup for the check and the connection
        lookups.set(0)
        get(client { lookups.incrementAndGet(); here })
        assertEquals(1, lookups.get())
    }

    @Test
    fun `the certificate is still the one of the name`() {
        answer = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
        assertThrows(IOException::class.java) { get(to = URI("https://other.example.org:${server.localPort}/")) }
        // And of an authority this machine knows
        assertThrows(IOException::class.java) { get(PinnedHttps({ true }, { here })) }
        assertTrue(asked.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { get(to = URI("http://site.example.org/")) }
    }

    @Test
    fun `a header cannot hold another request`() {
        for (h in listOf("X-A" to "1\r\nX-B: 2", "X\r\nY" to "1", "Host" to "127.0.0.1", "Transfer-Encoding" to "chunked")) {
            assertThrows(IllegalArgumentException::class.java) { client().send("GET", uri, mapOf(h), null, Duration.ofSeconds(1), 10) }
        }
    }

    @Test
    fun `a plugin never reaches an address of the local network`() {
        val http = PluginHttp("a.b", { listOf("localhost", "127.0.0.1", "169.254.169.254") })
        for (url in listOf("https://localhost/", "https://127.0.0.1/", "https://169.254.169.254/latest/meta-data", "https://[::1]/", "https://2130706433/")) {
            assertThrows(IllegalArgumentException::class.java) { http.request("GET", url, emptyMap(), null) }
        }
        assertFalse(SafeUrl.public(InetAddress.getByName("::ffff:127.0.0.1")))
    }
}
