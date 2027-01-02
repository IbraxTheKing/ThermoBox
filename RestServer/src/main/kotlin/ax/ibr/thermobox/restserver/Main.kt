package ax.ibr.thermobox.restserver

import ax.ibr.thermobox.common.config.ServerEnvironment
import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.persistence.dataservices.PersistenceFactory
import ax.ibr.thermobox.business.plugins.PluginEngineFile
import ax.ibr.thermobox.business.plugins.PluginEngineManager
import ax.ibr.thermobox.business.plugins.ServerPlugins
import ax.ibr.thermobox.business.security.JwtService
import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.business.users.FirstAdmin
import ax.ibr.thermobox.restserver.discovery.NetworkAnnouncer
import ax.ibr.thermobox.business.config.ConfigDriver
import ax.ibr.thermobox.restserver.filters.CorsPolicy
import ax.ibr.thermobox.restserver.health.ServerHealth
import ax.ibr.thermobox.restserver.net.TrustedProxies
import ax.ibr.thermobox.restserver.startup.SecurityReview
import ax.ibr.thermobox.restserver.tls.HttpsEndpoint
import ax.ibr.thermobox.restserver.tls.HttpsRequiredException
import ax.ibr.thermobox.restserver.tls.TlsConfig
import org.eclipse.jetty.server.HttpConnectionFactory
import ax.ibr.thermobox.restserver.update.RestComponent
import org.glassfish.jersey.jetty.JettyHttpContainerFactory
import org.glassfish.jersey.message.GZipEncoder
import org.glassfish.jersey.server.ResourceConfig
import org.glassfish.jersey.server.filter.EncodingFilter
import java.net.URI
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {

    // `--check-plugins PluginEngine.jar`: whether this engine works with this server and this Java,
    // then exits
    val check = args.indexOf("--check-plugins")
    if (check >= 0) {
        val jar = args.getOrNull(check + 1) ?: PluginEngineManager.FILE
        println("Server plugins: the engine works (" + PluginEngineFile.load(Path.of(jar)).use { ServerPlugins.selfTest(it.engine) } + ")")
        return
    }

    try {
        start()
    } catch (e: Exception) {
        // Said in one line; what is not a wrong setting comes with its details
        System.err.println("ThermoBox ${BuildInfo.text}: the server does not start: ${e.message ?: e.javaClass.simpleName}")
        if (e !is IllegalStateException && e !is IllegalArgumentException && e !is HttpsRequiredException) e.printStackTrace()
        // Jetty or the database may have left threads running: nothing must stay half started
        exitProcess(1)
    }
}

private fun start() {
    // Every setting is read now: a wrong one stops the server at its start, not on the first request,
    // and before any port opens.
    ServerEnvironment.variables
    val tokenTtl = JwtService.tokenTtl
    val tls = TlsConfig.fromEnvironment()
    val https = HttpsEndpoint.instance
    val cors = CorsPolicy.instance
    val registration = BusinessFactory.getRegistrationConfig()
    TrustedProxies.instance
    val driver = ConfigDriver.fromEnvironment()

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
    val host = tls.host
    val port = ServerEnvironment.variables["THERMOBOX_HTTP_PORT"]?.toIntOrNull() ?: 8080
    val baseUri = URI.create("http://$host:$port/")

    // Not started yet: no port is open
    val server = JettyHttpContainerFactory.createServer(baseUri, config, false)
    for (c in server.connectors) c.getConnectionFactory(HttpConnectionFactory::class.java)?.httpConfiguration?.sendServerVersion = false
    if (!tls.httpEnabled) server.connectors = emptyArray()
    // HTTPS required: its certificate and its port first. Without them nothing opens, HTTP neither
    if (https.required) https.prepare(server)

    // An empty database: its first ADMIN account, with a provisional password (never printed).
    // Before the port opens: whoever sees the server answer can log in.
    FirstAdmin.ensure()?.let(::println)

    server.start()

    // Otherwise in HTTPS too, on a port of its own, when an administrator (or THERMOBOX_HTTPS) turned it on
    if (!https.required) https.attach(server)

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
    val announcer = if (tls.httpEnabled) NetworkAnnouncer(port, host) else NetworkAnnouncer(tls.publicPort, host, httpsOnly = true)
    announcer.start()

    val health = ServerHealth.instance

    // Release the database connection pool when the server stops.
    Runtime.getRuntime().addShutdownHook(Thread {
        health.started = false
        announcer.stop()
        plugins.stop()
        pluginEngine.stop()
        alerts.stop()
        audit.stop()
        updates.stop()
        PersistenceFactory.close()
    })

    health.started = true

    println("ThermoBox ${BuildInfo.text} - REST server started (JWT lifetime: ${tokenTtl.toMinutes()} min). It answers on:")
    if (tls.httpEnabled) println("  - http://$host:$port (not encrypted)")
    https.describe()?.let { println("  - $it") }
    val warnings = SecurityReview.warnings(tls, cors, registration, driver)
    if (driver.type == ConfigDriver.DriverType.SIMULATED) println("ThermoBox: TEST MODE, the devices are simulated and their temperatures invented (THERMOBOX_DRIVER=simulated). Real devices: THERMOBOX_DRIVER=mqtt")
    warnings.forEach { println("[ThermoBox security] $it") }
    if (warnings.isNotEmpty()) println("[ThermoBox security] In production: ${SecurityReview.GUIDE}")
}
