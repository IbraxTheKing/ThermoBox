package ax.ibr.thermobox.restserver.tls

import org.eclipse.jetty.server.Handler
import org.eclipse.jetty.server.Request
import org.eclipse.jetty.server.Response
import org.eclipse.jetty.server.Server
import org.eclipse.jetty.server.ServerConnector
import org.eclipse.jetty.util.Callback
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Path
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class HttpsEndpointTest {

    private fun freePort() = ServerSocket(0).use { it.localPort }

    private fun server(): Server = Server().apply {
        addConnector(ServerConnector(this).apply { host = "127.0.0.1" })
        handler = object : Handler.Abstract() {
            override fun handle(request: Request, response: Response, callback: Callback): Boolean {
                response.write(true, java.nio.ByteBuffer.wrap(request.httpURI.scheme.toByteArray()), callback)
                return true
            }
        }
        start()
    }

    /** The answer and the certificate, whatever it is. */
    private fun https(port: Int): Pair<String, X509Certificate> {
        val any = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        val c = URI("https://127.0.0.1:$port/").toURL().openConnection() as HttpsURLConnection
        c.sslSocketFactory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(any), null) }.socketFactory
        c.setHostnameVerifier { _, _ -> true }
        c.connectTimeout = 3000
        c.readTimeout = 3000
        return String(c.inputStream.readAllBytes()) to c.serverCertificates.first() as X509Certificate
    }

    @Test
    fun `turned on and off while the server runs, and kept`(@TempDir dir: Path) {
        val config = TlsConfig(host = "127.0.0.1", httpsPort = freePort(), dataDirectory = dir)
        val server = server()
        try {
            val http = (server.connectors.first() as ServerConnector).localPort
            val e = HttpsEndpoint(config)
            e.attach(server)
            assertFalse(e.status().enabled)
            assertNull(e.port)

            e.set(true)
            val s = e.status()
            assertTrue(s.running && s.enabled && s.selfSigned == true)
            assertEquals(config.httpsPort, e.port)
            val (answer, certificate) = https(config.httpsPort)
            assertEquals("https", answer)
            assertEquals(s.fingerprint, TlsKeys.fingerprint(certificate))
            // HTTP still answers
            assertEquals("http", URI("http://127.0.0.1:$http/").toURL().readText())

            // At the next start, the same certificate
            e.close()
            Thread.sleep(1200)
            assertThrows(java.io.IOException::class.java) { https(config.httpsPort) }
            val again = HttpsEndpoint(config)
            again.attach(server)
            assertEquals(s.fingerprint, again.status().fingerprint)
            again.set(false)
            assertFalse(again.status().running)
            assertFalse(HttpsEndpoint(config).status().enabled)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `a port in use is said, and HTTP goes on`(@TempDir dir: Path) {
        val taken = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val server = server()
        try {
            val e = HttpsEndpoint(TlsConfig(host = "127.0.0.1", httpsPort = taken.localPort, dataDirectory = dir))
            e.attach(server)
            assertThrows(IllegalStateException::class.java) { e.set(true) }
            assertFalse(e.status().enabled)
            assertEquals(1, server.connectors.size)

            // Decided on the machine: the server starts all the same, and a client cannot change it
            val forced = HttpsEndpoint(TlsConfig(https = true, host = "127.0.0.1", httpsPort = taken.localPort, dataDirectory = dir))
            forced.attach(server)
            assertNotNull(forced.status().error)
            assertTrue(forced.status().locked)
            assertThrows(IllegalStateException::class.java) { forced.set(false) }
        } finally {
            taken.close()
            server.stop()
        }
    }
}
