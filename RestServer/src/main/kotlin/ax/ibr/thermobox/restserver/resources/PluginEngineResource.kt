package ax.ibr.thermobox.restserver.resources

import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.business.plugins.PluginEngineStatus
import ax.ibr.thermobox.restserver.audit.Audited
import ax.ibr.thermobox.restserver.security.currentUser
import ax.ibr.utils.rest.RequiresRole
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.core.SecurityContext
import java.io.IOException

/**
 * The plugin engine (Serveur › Plugins), for the administrators: an option of the server, not
 * installed at first. Install (in the background: GET says where it is), remove.
 */
@Path("api/v2/plugin-engine")
@Produces(MediaType.APPLICATION_JSON)
class PluginEngineResource {

    private val engine = BusinessFactory.getPluginEngine()

    @Context
    private lateinit var security: SecurityContext

    @GET
    @RequiresRole("ADMIN")
    fun status(): PluginEngineStatus = engine.status()

    /** The versions that can be installed, with the plugins in use each would stop. */
    @GET
    @Path("/versions")
    @RequiresRole("ADMIN")
    fun versions(): Response = try {
        Response.ok(engine.versions()).build()
    } catch (e: IOException) {
        Response.status(Response.Status.BAD_GATEWAY).entity(mapOf("error" to e.message)).build()
    }

    /** `?version=27.2.0`: that one; without it, the version of this server. */
    @POST
    @Path("/install")
    @RequiresRole("ADMIN")
    @Audited("engine.install", body = false)
    fun install(@QueryParam("version") version: String?): Response =
        handle(Response.Status.ACCEPTED) { engine.install(security.currentUser.username, version?.trim()?.ifEmpty { null }) }

    /** The plugins stop; they, their settings and their tables are kept. */
    @DELETE
    @RequiresRole("ADMIN")
    @Audited("engine.remove", body = false)
    fun remove(): Response = handle(Response.Status.OK) { engine.remove() }

    private fun handle(ok: Response.Status, block: () -> Unit): Response = try {
        block()
        Response.status(ok).entity(engine.status()).build()
    } catch (e: IllegalStateException) {
        Response.status(Response.Status.CONFLICT).entity(mapOf("error" to e.message)).build()
    } catch (e: IllegalArgumentException) {
        Response.status(Response.Status.BAD_REQUEST).entity(mapOf("error" to e.message)).build()
    }
}
