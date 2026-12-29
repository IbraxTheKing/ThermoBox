package ax.ibr.thermobox.restserver.tls

import org.eclipse.jetty.server.HttpConfiguration
import org.eclipse.jetty.server.HttpConnectionFactory
import org.eclipse.jetty.server.SecureRequestCustomizer
import org.eclipse.jetty.server.Server
import org.eclipse.jetty.server.ServerConnector
import org.eclipse.jetty.server.SslConnectionFactory
import org.eclipse.jetty.util.ssl.SslContextFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** HTTPS as an administrator sees it (GET /api/v2/server/https). */
data class HttpsStatus(
    /** Wanted: by an administrator, or by the machine. */
    val enabled: Boolean,
    val running: Boolean,
    /** Set by THERMOBOX_HTTPS on the machine: cannot be changed from a client. */
    val locked: Boolean,
    /** The port the clients use. */
    val port: Int,
    /** Why it does not run although it is wanted. */
    val error: String?,
    /** Made by the server: the clients cannot check it, they compare [fingerprint]. */
    val selfSigned: Boolean?,
    /** SHA-256 of the certificate, « AB:CD:… ». */
    val fingerprint: String?,
    val validUntil: String?,
    val names: List<String>,
)

/**
 * The API in HTTPS, on a port of its own beside HTTP: the same server answers both, nothing is
 * redirected. Off at first; an administrator turns it on or off from a client, at once, without a
 * restart (kept in `tls/https.properties` of the data folder), unless THERMOBOX_HTTPS decides.
 * While it is off it costs nothing: no thread, no key.
 *
 * HTTPS that cannot start (port taken, certificate unreadable) never stops the server: HTTP
 * answers and [status] says why.
 *
 * A certificate given as files is read again once an hour when it changed: a renewal (Let's
 * Encrypt every 60 to 90 days) is taken without a restart.
 */
class HttpsEndpoint(private val config: TlsConfig) {

    private class Running(val connector: ServerConnector, val keys: TlsKeys.Loaded, val stopWatching: () -> Unit) {
        @Volatile var current: TlsKeys.Loaded = keys
    }

    private val file: Path get() = config.dataDirectory.resolve("tls").resolve("https.properties")
    private var server: Server? = null

    @Volatile private var running: Running? = null
    @Volatile private var error: String? = null

    private fun wanted(): Boolean = config.https ?: runCatching {
        Properties().apply { Files.newInputStream(file).use { load(it) } }.getProperty("enabled") == "true"
    }.getOrDefault(false)

    /** The port of the clients while it runs, else null. */
    val port: Int? get() = if (running != null) config.publicPort else null

    fun status(): HttpsStatus {
        val keys = running?.current
        return HttpsStatus(
            enabled = wanted(), running = running != null, locked = config.https != null, port = config.publicPort, error = error,
            selfSigned = keys?.selfSigned, fingerprint = keys?.fingerprint, validUntil = keys?.certificate?.notAfter?.toInstant()?.toString(),
            names = keys?.let { SelfSignedCertificate.namesOf(it.certificate).sorted() } ?: emptyList(),
        )
    }

    /** [server] (started) also answers in HTTPS when it is wanted. */
    @Synchronized
    fun attach(server: Server) {
        this.server = server
        if (!wanted()) return
        try {
            open()
            println("ThermoBox: HTTPS on port ${config.httpsPort} (certificate: ${running?.keys?.source}, SHA-256 ${running?.keys?.fingerprint})")
        } catch (e: Exception) {
            System.err.println("ThermoBox: no HTTPS, HTTP only: $error")
        }
    }

    /**
     * Turns HTTPS on or off now, and for the next starts.
     * @throws IllegalStateException decided by the machine, or it cannot start: nothing is changed then
     */
    @Synchronized
    fun set(enabled: Boolean) {
        check(config.https == null) { "HTTPS is set on the machine of the server (THERMOBOX_HTTPS)" }
        if (enabled) {
            try {
                open()
            } catch (e: Exception) {
                val why = error
                error = null
                throw IllegalStateException("HTTPS cannot start: $why", e)
            }
        } else {
            close()
            error = null
        }
        save(enabled)
    }

    private fun save(enabled: Boolean) {
        Files.createDirectories(file.parent)
        val tmp = file.resolveSibling("https.properties.tmp")
        Files.writeString(tmp, "# HTTPS of the REST server, set by an administrator\nenabled=$enabled\n")
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun open() {
        if (running != null) return
        val server = checkNotNull(server) { "The server is not started" }
        var connector: ServerConnector? = null
        try {
            val keys = TlsKeys.load(config)
            val ssl = SslContextFactory.Server().apply {
                use(keys)
                // Old protocols off (TLS 1.2 and 1.3 only)
                setIncludeProtocols("TLSv1.3", "TLSv1.2")
            }
            val http = HttpConfiguration().apply {
                sendServerVersion = false
                // The server is reached under names its certificate may not have (an address of the
                // local network with a self-signed certificate): not refused for it
                addCustomizer(SecureRequestCustomizer().apply { isSniHostCheck = false })
            }
            // One thread to accept, one to select: enough for the clients of a server like this one
            val c = ServerConnector(server, 1, 1, SslConnectionFactory(ssl, "http/1.1"), HttpConnectionFactory(http)).apply {
                host = config.host
                port = config.httpsPort
            }
            connector = c
            server.addConnector(c)
            c.start()
            lateinit var r: Running
            r = Running(c, keys, watch(keys, ssl) { r.current = it })
            running = r
            error = null
        } catch (e: Exception) {
            connector?.let { c -> runCatching { c.stop() }; server.removeConnector(c) }
            error = (generateSequence<Throwable>(e) { it.cause }.firstNotNullOfOrNull { t -> t.message?.takeIf { it.isNotBlank() } } ?: e.javaClass.simpleName).take(300)
            throw e
        }
    }

    @Synchronized
    fun close() {
        val r = running ?: return
        running = null
        r.stopWatching()
        // Aside: this may be the answer to a request that came through this very connector
        Thread({
            Thread.sleep(CLOSE_AFTER_MS)
            runCatching { r.connector.stop() }
            runCatching { server?.removeConnector(r.connector) }
        }, "https-close").apply { isDaemon = true }.start()
    }

    private fun SslContextFactory.Server.use(keys: TlsKeys.Loaded) {
        keyStore = keys.keyStore
        keyStorePassword = keys.password
        setKeyManagerPassword(keys.password)
    }

    /** Reads the certificate files again when they change (checked hourly). */
    private fun watch(keys: TlsKeys.Loaded, ssl: SslContextFactory.Server, onNew: (TlsKeys.Loaded) -> Unit): () -> Unit {
        if (keys.watched.isEmpty()) return {}
        var seen = stamps(keys.watched)
        val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "thermobox-tls-reload").apply { isDaemon = true } }
        timer.scheduleWithFixedDelay({
            val now = stamps(keys.watched)
            if (now != seen) {
                try {
                    val fresh = TlsKeys.load(config)
                    ssl.reload { (it as SslContextFactory.Server).use(fresh) }
                    onNew(fresh)
                    seen = now
                    println("ThermoBox: HTTPS certificate reloaded (${fresh.source}, until ${fresh.certificate.notAfter})")
                } catch (e: Exception) {
                    // A renewal half written: tried again at the next check
                    System.err.println("ThermoBox: the new HTTPS certificate could not be read, the current one stays: ${e.message}")
                }
            }
        }, 1, 1, TimeUnit.HOURS)
        return { timer.shutdownNow() }
    }

    private fun stamps(files: List<Path>) = files.map { runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L) }

    companion object {
        private const val CLOSE_AFTER_MS = 500L

        /** The one of this server; attached by the program (Main). */
        val instance: HttpsEndpoint by lazy { HttpsEndpoint(TlsConfig.fromEnvironment()) }
    }
}
