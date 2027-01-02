package ax.ibr.thermobox.restserver.tls

import ax.ibr.thermobox.restserver.health.Health
import org.eclipse.jetty.server.Handler
import org.eclipse.jetty.server.Request
import org.eclipse.jetty.server.Response
import org.eclipse.jetty.server.Server
import org.eclipse.jetty.server.ServerConnector
import org.eclipse.jetty.util.Callback
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** HTTPS required: it runs, or nothing does. */
class HttpsRequiredTest {

    private fun env(vararg v: Pair<String, String>) = TlsConfig.fromEnvironment(v.associate { (k, x) -> "THERMOBOX_$k" to x })

    @Test
    fun `the settings together`() {
        env().let { assertTrue(it.httpEnabled && !it.required); assertNull(it.https) }
        // Required: no HTTP unless written so, and a client cannot turn it off
        env("HTTPS_REQUIRED" to "true").let { assertTrue(it.required && it.https == true); assertFalse(it.httpEnabled) }
        env("HTTPS_REQUIRED" to "true", "HTTP_ENABLED" to "true").let { assertTrue(it.required && it.httpEnabled) }
        // No HTTP: HTTPS cannot fail silently either
        env("HTTP_ENABLED" to "false").let { assertTrue(it.required && it.https == true) }
        env("HTTP_ENABLED" to "false", "HTTPS_ENABLED" to "true").let { assertTrue(it.required) }
        assertEquals(true, env("HTTPS_ENABLED" to "true").https)
        for (bad in listOf(
            arrayOf("HTTP_ENABLED" to "false", "HTTPS" to "false"), arrayOf("HTTPS_REQUIRED" to "true", "HTTPS" to "false"),
            arrayOf("HTTPS" to "true", "HTTPS_ENABLED" to "false"), arrayOf("HTTPS_REQUIRED" to "maybe"),
        )) assertThrows(IllegalStateException::class.java) { env(*bad) }
        assertFalse("s3cret" in env("TLS_KEYSTORE" to "/k.p12", "TLS_KEYSTORE_PASSWORD" to "s3cret").toString())
    }

    private fun freePort() = ServerSocket(0).use { it.localPort }

    /** As Main makes it: not started, with an HTTP connector or none. */
    private fun server(http: Int?): Server = Server().apply {
        if (http != null) addConnector(ServerConnector(this).apply { host = "127.0.0.1"; port = http })
        handler = object : Handler.Abstract() {
            override fun handle(request: Request, response: Response, callback: Callback): Boolean { response.write(true, null, callback); return true }
        }
    }

    private fun tls(port: Int, protocol: String? = null): String {
        val any = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<java.security.cert.X509Certificate>, a: String) {}
            override fun checkServerTrusted(c: Array<java.security.cert.X509Certificate>, a: String) {}
            override fun getAcceptedIssuers() = emptyArray<java.security.cert.X509Certificate>()
        }
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(any), null) }
        (context.socketFactory.createSocket("127.0.0.1", port) as SSLSocket).use { s ->
            s.soTimeout = 3000
            if (protocol != null) s.enabledProtocols = arrayOf(protocol)
            s.startHandshake()
            return s.session.protocol
        }
    }

    private fun open(port: Int) = runCatching { Socket("127.0.0.1", port).close() }.isSuccess

    @Test
    fun `HTTPS alone, in TLS 1-2 and 1-3`(@TempDir dir: Path) {
        val config = TlsConfig(https = true, required = true, httpEnabled = false, host = "127.0.0.1", httpsPort = freePort(), dataDirectory = dir)
        val server = server(null)
        val e = HttpsEndpoint(config)
        try {
            assertEquals(Health.DOWN, e.health())
            e.prepare(server)
            server.start()
            assertEquals(Health.UP, e.health())
            assertEquals(1, server.connectors.size)
            assertEquals("TLSv1.3", tls(config.httpsPort))
            assertEquals("TLSv1.2", tls(config.httpsPort, "TLSv1.2"))
            assertTrue(e.describe()!!.contains(e.status().fingerprint!!))
            assertTrue(e.status().let { it.locked && it.required && !it.httpEnabled })
            assertThrows(IllegalStateException::class.java) { e.set(false) }
        } finally {
            server.stop()
        }
        assertEquals(Health.DOWN, e.health())
    }

    private fun pem(type: String, der: ByteArray) = "-----BEGIN $type-----\n${Base64.getMimeEncoder().encodeToString(der)}\n-----END $type-----\n"

    @Test
    fun `without HTTPS nothing opens, and the reason is said`(@TempDir dir: Path) {
        val taken = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val http = freePort()
        fun refused(c: TlsConfig): String {
            val server = server(http)
            val message = assertThrows(HttpsRequiredException::class.java) { HttpsEndpoint(c).prepare(server) }.message!!
            // The HTTP connector is there, but nobody started it
            assertFalse(open(http), "HTTP answers instead of HTTPS")
            return message
        }
        val base = TlsConfig(https = true, required = true, httpEnabled = true, host = "127.0.0.1", httpsPort = freePort(), dataDirectory = dir)
        try {
            assertTrue("port ${taken.localPort}" in refused(base.copy(httpsPort = taken.localPort)))
        } finally {
            taken.close()
        }
        val good = SelfSignedCertificate.generate(setOf("localhost"))
        val other = SelfSignedCertificate.generate(setOf("localhost"))
        val old = SelfSignedCertificate.generate(setOf("localhost"), now = Instant.parse("2020-01-01T00:00:00Z"))
        val cert = Files.writeString(dir.resolve("cert.pem"), pem("CERTIFICATE", good.certificate.encoded))
        val key = Files.writeString(dir.resolve("key.pem"), pem("PRIVATE KEY", other.keyPair.private.encoded))
        assertTrue("does not exist" in refused(base.copy(certFile = cert, keyFile = dir.resolve("none.pem"))))
        assertTrue("not the one of this certificate" in refused(base.copy(certFile = cert, keyFile = key)))
        Files.writeString(cert, pem("CERTIFICATE", old.certificate.encoded))
        Files.writeString(key, pem("PRIVATE KEY", old.keyPair.private.encoded))
        assertTrue("expired" in refused(base.copy(certFile = cert, keyFile = key)))
        Files.writeString(cert, "not a certificate")
        refused(base.copy(certFile = cert, keyFile = key))
    }
}
