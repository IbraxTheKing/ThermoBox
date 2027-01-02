package ax.ibr.thermobox.restserver.resources

import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.business.registration.Invitation
import ax.ibr.thermobox.business.registration.RegistrationMode
import ax.ibr.thermobox.restserver.audit.Audited
import ax.ibr.thermobox.restserver.security.currentUser
import ax.ibr.utils.rest.RequiresRole
import jakarta.ws.rs.Consumes
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.Produces
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.core.SecurityContext
import java.time.Duration

/** Invitations to create an account (ADMIN), for THERMOBOX_REGISTRATION_MODE=invitation. */
@Path("api/v2/invitations")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
class InvitationResource {

    private val invitations get() = BusinessFactory.getInvitations()

    /** Those that can still be used, without their codes. */
    @GET
    @RequiresRole("ADMIN")
    fun list(): List<Invitation> = invitations.list()

    /**
     * {"days": 7, "note": "Nouvelle collègue"} → 201 {"id": …, "code": …, "expiresAt": …}. The code is
     * only given here; it goes in the registration: POST /api/v2/users {"username", "password", "invitation"}.
     */
    @POST
    @RequiresRole("ADMIN")
    @Audited("invitation.create")
    fun create(request: InvitationRequest?, @Context security: SecurityContext): Response = try {
        check(BusinessFactory.getRegistrationConfig().mode == RegistrationMode.INVITATION) { "The server does not work with invitations (THERMOBOX_REGISTRATION_MODE=invitation)" }
        val days = request?.days ?: 7
        require(days in 1..90) { "days: from 1 to 90" }
        val (invitation, code) = invitations.create(Duration.ofDays(days.toLong()), request?.note, security.currentUser.username)
        Response.status(Response.Status.CREATED).entity(
            mapOf("id" to invitation.id, "code" to code, "note" to invitation.note, "createdAt" to invitation.createdAt, "expiresAt" to invitation.expiresAt),
        ).build()
    } catch (e: IllegalStateException) {
        Response.status(Response.Status.CONFLICT).entity(mapOf("error" to e.message)).build()
    }

    @DELETE
    @Path("/{id}")
    @RequiresRole("ADMIN")
    @Audited("invitation.remove")
    fun remove(@PathParam("id") id: String): Response =
        if (invitations.remove(id)) Response.noContent().build()
        else Response.status(Response.Status.NOT_FOUND).entity(mapOf("error" to "No such invitation")).build()
}

class InvitationRequest {
    var days: Int? = null
    var note: String? = null
}
