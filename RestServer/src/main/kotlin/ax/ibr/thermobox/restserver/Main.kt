package ax.ibr.thermobox.restserver

import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.persistence.dataservices.PersistenceFactory
import ax.ibr.thermobox.business.plugins.PluginEngineFile
import ax.ibr.thermobox.business.plugins.PluginEngineManager
import ax.ibr.thermobox.business.plugins.ServerPlugins
import ax.ibr.thermobox.business.security.JwtService
import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.business.users.FirstAdmin
import ax.ibr.thermobox.restserver.discovery.NetworkAnnouncer
import ax.ibr.thermobox.restserver.tls.HttpsEndpoint
import ax.ibr.thermobox.restserver.update.RestComponent
import org.glassfish.jersey.jetty.JettyHttpContainerFactory
import org.glassfish.jersey.message.GZipEncoder
import org.glassfish.jersey.server.ResourceConfig
import org.glassfish.jersey.server.filter.EncodingFilter
import java.net.URI
import java.nio.file.Path

fun main(args: Array<String>) {

    // `--check-plugins PluginEngine.jar`: whether this engine works with this server and this Java,
    // then exits
    val check = args.indexOf("--check-plugins")
    if (check >= 0) {
        val jar = args.getOrNull(check + 1) ?: PluginEngineManager.FILE
        println("Server plugins: the engine works (" + PluginEngineFile.load(Path.of(jar)).use { ServerPlugins.selfTest(it.engine) } + ")")
        return
    }

    // Load the JWT config now so a bad THERMOBOX_JWT_SECRET fails at startup, not on the first request.
    val tokenTtl = JwtService.tokenTtl
    // The same for the THERMOBOX_HTTPS and THERMOBOX_TLS variables
    val https = HttpsEndpoint.instance

    val config = ResourceConfig().packages(
        "ax.ibr.thermobox.restserver.resources",
        "ax.ibr.thermobox.restserver.filters",
        "ax.ibr.thermobox.restserver.exceptions"
    )
    // Responses compressed with gzip for the clients that accept it (every browser): the JSON of
    // the curves shrinks about tenfold.
    EncodingFilter.enableFor(config, GZipEncoder::class.java)

    // Local development: localhost:8080. In Docker, set THERMOBOX_HTTP_HOST=0.0.0.0, otherwise the
    // server only listens on the container's loopback and is unreachable from outside.
    val host = System.getenv("THERMOBOX_HTTP_HOST")?.takeIf { it.isNotBlank() } ?: "localhost"
    val port = System.getenv("THERMOBOX_HTTP_PORT")?.toIntOrNull() ?: 8080
    val baseUri = URI.create("http://$host:$port/")

    // An empty database: its first ADMIN account, with a provisional password (never printed).
    // Before the port opens: whoever sees the server answer can log in.
    FirstAdmin.ensure()?.let(::println)

    val server = JettyHttpContainerFactory.createServer(
        baseUri,
        config
    )

    // In HTTPS too, on a port of its own, when an administrator (or THERMOBOX_HTTPS) turned it on
    https.attach(server)

    // Listen to the boxes
    BusinessFactory.getDriver().listen()

    // Daily check for new versions, and switch when another server sharing the data folder installed one.
    val updates = BusinessFactory.getUpdateService()
    updates.start(RestComponent())

    // Temperature alerts: the rooms are watched here, whether a client is connected or not
    // (THERMOBOX_ALERTS=false: not by this server).
    val alerts = BusinessFactory.getAlertMonitor()
    alerts.start()

    // The log of the changes (Serveur › Journal): what is older than its retention goes every day
    val audit = BusinessFactory.getAuditLog()
    audit.start()

    // Server plugins (Serveur › Plugins), when their engine is installed: it is loaded, then those
    // enabled start (THERMOBOX_PLUGINS=false: none on this server).
    val plugins = BusinessFactory.getServerPlugins()
    val pluginEngine = BusinessFactory.getPluginEngine()
    pluginEngine.start()

    // Found by the clients of the local network (THERMOBOX_DISCOVERY=false: not announced)
    val announcer = NetworkAnnouncer(port, host)
    announcer.start()

    // Release the database connection pool when the server stops.
    Runtime.getRuntime().addShutdownHook(Thread {
        announcer.stop()
        plugins.stop()
        pluginEngine.stop()
        alerts.stop()
        audit.stop()
        updates.stop()
        PersistenceFactory.close()
    })

    println("ThermoBox ${BuildInfo.text} - REST server started on $baseUri (JWT lifetime: ${tokenTtl.toMinutes()} min)")

}
