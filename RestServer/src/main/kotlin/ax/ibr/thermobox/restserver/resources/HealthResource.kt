package ax.ibr.thermobox.restserver.resources

import ax.ibr.thermobox.restserver.health.Health
import ax.ibr.thermobox.restserver.health.ServerHealth
import ax.ibr.utils.rest.PublicEndpoint
import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response

/**
 * The state of the server ([ServerHealth]), without an account and outside `api/`: 200 or 503, and
 * nothing more than UP, DOWN or OFF (not used). Neither version, nor address, nor error.
 */
@Path("health")
@Produces(MediaType.APPLICATION_JSON)
@PublicEndpoint
class HealthResource {

    private val health get() = ServerHealth.instance

    /** {"status": "UP", "components": {"server": "UP", "database": "UP", "https": "UP", "mqtt": "OFF"}} */
    @GET
    fun health(): Response {
        val parts = health.components()
        val up = parts.values.none { it == Health.DOWN }
        return answer(up, mapOf("components" to parts.mapValues { it.value.name }))
    }

    /** The process answers. */
    @GET
    @Path("/live")
    fun live(): Response = answer(true)

    /** The server can serve the clients: the check of the Docker image. */
    @GET
    @Path("/ready")
    fun ready(): Response = answer(health.ready())

    private fun answer(up: Boolean, more: Map<String, Any> = emptyMap()): Response =
        Response.status(if (up) 200 else 503).header("Cache-Control", "no-store").entity(mapOf("status" to if (up) "UP" else "DOWN") + more).build()
}
