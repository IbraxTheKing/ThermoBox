package ax.ibr.thermobox.restserver.health

import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.persistence.dataservices.PersistenceFactory
import ax.ibr.thermobox.restserver.tls.HttpsEndpoint
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class Health { UP, DOWN, OFF }

/**
 * The state of the server, for what watches it (Docker, a reverse proxy, a supervision tool):
 * - live: the process answers;
 * - ready: it can serve the clients: started, its database answers, and HTTPS runs when it is
 *   required (HTTP alone is then no proof of anything);
 * - health: every part it cannot do without, the MQTT broker included when the boxes are real.
 *   The broker is not part of « ready »: without it the clients still work.
 */
class ServerHealth(
    private val database: () -> Boolean,
    private val https: () -> Health,
    private val mqtt: () -> Health,
    private val now: () -> Long = { System.nanoTime() },
) {
    /** Set by the program (Main) once everything is started, cleared when it stops. */
    @Volatile var started = false

    private var checkedAt = 0L
    private var databaseUp: Boolean? = null

    /** Asked to the database every [KEEP_NS] at most: these addresses are open to all. */
    @Synchronized
    private fun databaseState(): Health {
        val last = databaseUp
        val up = if (last != null && now() - checkedAt < KEEP_NS) last else inTime(database).also { databaseUp = it; checkedAt = now() }
        return if (up) Health.UP else Health.DOWN
    }

    fun ready(): Boolean = started && https() != Health.DOWN && databaseState() == Health.UP

    fun components(): Map<String, Health> = linkedMapOf(
        "server" to if (started) Health.UP else Health.DOWN, "database" to databaseState(), "https" to https(), "mqtt" to mqtt(),
    )

    companion object {
        private const val KEEP_NS = 3_000_000_000L
        private const val LIMIT_MS = 2_500L
        private val checker = Executors.newCachedThreadPool { r -> Thread(r, "thermobox-health").apply { isDaemon = true } }

        /** False past the limit: a database that does not answer makes its client wait, not fail. */
        private fun inTime(check: () -> Boolean): Boolean {
            val f = checker.submit<Boolean> { runCatching(check).getOrDefault(false) }
            return try { f.get(LIMIT_MS, TimeUnit.MILLISECONDS) } catch (e: Exception) { f.cancel(true); false }
        }

        val instance: ServerHealth by lazy {
            ServerHealth(
                database = { PersistenceFactory.ping() },
                https = { HttpsEndpoint.instance.health() },
                mqtt = { when (BusinessFactory.getDriver().connected) { null -> Health.OFF; true -> Health.UP; false -> Health.DOWN } },
            )
        }
    }
}
