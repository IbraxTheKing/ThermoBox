package ax.ibr.thermobox.restserver

import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.persistence.dataservices.PersistenceFactory
import ax.ibr.thermobox.business.security.JwtService
import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.business.users.FirstAdmin
import ax.ibr.thermobox.restserver.update.RestComponent
import org.glassfish.jersey.jetty.JettyHttpContainerFactory
import org.glassfish.jersey.message.GZipEncoder
import org.glassfish.jersey.server.ResourceConfig
import org.glassfish.jersey.server.filter.EncodingFilter
import java.net.URI

fun main(args: Array<String>) {

    // `--check-plugins`: whether the server plugins' JavaScript engine works here, then exits
    if ("--check-plugins" in args) {
        println(ax.ibr.thermobox.business.plugins.ServerPlugins.selfTest())
        return
    }

    // Load the JWT config now so a bad THERMOBOX_JWT_SECRET fails at startup, not on the first request.
    val tokenTtl = JwtService.tokenTtl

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

    val server = JettyHttpContainerFactory.createServer(
        baseUri,
        config
    )

    // An empty database: its first ADMIN account, with a provisional password (never printed)
    FirstAdmin.ensure()?.let(::println)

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

    // Server plugins (Serveur › Plugins serveur): those enabled start, their tasks with them
    // (THERMOBOX_PLUGINS=false: none on this server).
    val plugins = BusinessFactory.getServerPlugins()
    plugins.start()

    // Release the database connection pool when the server stops.
    Runtime.getRuntime().addShutdownHook(Thread {
        plugins.stop()
        alerts.stop()
        audit.stop()
        updates.stop()
        PersistenceFactory.close()
    })

    println("ThermoBox ${BuildInfo.text} - REST server started on $baseUri (JWT lifetime: ${tokenTtl.toMinutes()} min)")

}
