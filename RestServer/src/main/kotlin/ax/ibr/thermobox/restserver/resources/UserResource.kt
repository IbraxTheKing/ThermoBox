package ax.ibr.thermobox.restserver.resources


import ax.ibr.thermobox.restserver.audit.Audited
import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.business.security.PasswordHasher
import ax.ibr.thermobox.business.security.ProvisionalPasswords
import ax.ibr.thermobox.restserver.dto.ProvisionalPasswordDto
import ax.ibr.thermobox.business.registration.RegistrationMode
import ax.ibr.thermobox.business.security.SecurityLog
import ax.ibr.thermobox.common.entities.User
import ax.ibr.thermobox.restserver.dto.RegistrationRequest
import ax.ibr.thermobox.restserver.filters.ClientAddressFilter
import ax.ibr.thermobox.restserver.security.IdentifiesCaller
import ax.ibr.thermobox.restserver.security.JwtPrincipal
import jakarta.ws.rs.container.ContainerRequestContext
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import ax.ibr.thermobox.restserver.dto.AccessDto
import ax.ibr.thermobox.restserver.dto.AccessRequest
import ax.ibr.thermobox.restserver.dto.UserDto
import ax.ibr.utils.exceptions.AlreadyExistsException
import ax.ibr.utils.rest.PublicEndpoint
import ax.ibr.utils.rest.RequiresAuth
import ax.ibr.utils.rest.RequiresRole
import jakarta.ws.rs.Consumes
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.PUT
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.Produces
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.core.SecurityContext
import javax.naming.InvalidNameException


@Path("api/v2/users")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
class UserResource {
    private val service = BusinessFactory.getUserService()
    private val roomService = BusinessFactory.getRoomService()
    private val access = BusinessFactory.getAccessService()

    @GET
    @Path("/{id}")
    @RequiresAuth(roles = ["ADMIN"], allowOwner = true)
    fun getById(
        @PathParam("id") id: Long
    ): Response {
        val user = service.getById(id) ?: return notFound()
        return Response.ok(UserDto.from(user)).build()
    }

    @GET
    @RequiresRole("ADMIN")
    fun getAll(): List<UserDto> {
        return service.getAll().map(UserDto::from)
    }

    /**
     * Registration: the account is always created as VIEWER, whatever the body says.
     * {"username", "password", "invitation"?}. Who may: THERMOBOX_REGISTRATION_MODE ([RegistrationMode]), else 403
     * with `"code"`: `registration_disabled`, `registration_admin` or `invitation_invalid`. An ADMIN
     * signed in always may, without limit. Too many attempts: 429 `registration_limited`, with Retry-After.
     *
     * What does not depend on the name is refused first: a closed server does not say whether an
     * account exists.
     */
    @POST
    @PublicEndpoint
    @IdentifiesCaller
    @Audited("user.create", target = "user")
    fun add(request: RegistrationRequest?, @Context security: SecurityContext, @Context context: ContainerRequestContext): Response {
        if (security.userPrincipal is JwtPrincipal && security.isUserInRole("ADMIN")) return create(request)

        val mode = BusinessFactory.getRegistrationConfig().mode
        if (mode == RegistrationMode.DISABLED) return error(Response.Status.FORBIDDEN, "This server takes no registration", "registration_disabled")
        if (mode == RegistrationMode.ADMIN) return error(Response.Status.FORBIDDEN, "Ask an administrator for an account", "registration_admin")

        val address = ClientAddressFilter.address(context)
        BusinessFactory.getRegistrationLimiter().attempt(address)?.let { wait ->
            SecurityLog.warn("registrations refused", "too many from ${address?.hostAddress ?: "?"} or in all (THERMOBOX_REGISTRATION_MAX_…)", "${address?.hostAddress}")
            return Response.status(Response.Status.TOO_MANY_REQUESTS).header("Retry-After", maxOf(1, wait.toSeconds()))
                .entity(mapOf("error" to "Too many registrations. Please try again later.", "code" to "registration_limited")).build()
        }
        // Each one hashes a password (BCrypt, slow on purpose): a few at once, the others wait a little
        if (!HASHING.tryAcquire(5, TimeUnit.SECONDS)) {
            return Response.status(Response.Status.SERVICE_UNAVAILABLE).header("Retry-After", 5)
                .entity(mapOf("error" to "The server is busy. Please try again.", "code" to "busy")).build()
        }
        try {
            if (mode != RegistrationMode.INVITATION) return create(request)
            val invitations = BusinessFactory.getInvitations()
            val invitation = invitations.take(request?.invitation)
                ?: return error(Response.Status.FORBIDDEN, "This invitation is not valid, or no longer", "invitation_invalid")
            var created = false
            try {
                return create(request).also { created = it.status == Response.Status.CREATED.statusCode }
            } finally {
                // A name already taken, a password refused: the invitation is not lost for it
                if (!created) invitations.giveBack(invitation)
            }
        } finally {
            HASHING.release()
        }
    }

    private fun create(request: RegistrationRequest?): Response {
        val username = request?.username?.trim().orEmpty()
        val password = request?.password.orEmpty()
        if (username.isEmpty() || password.isEmpty()) {
            return error(Response.Status.BAD_REQUEST, "username and password are required")
        }
        if (PasswordHasher.isTooLong(password)) return passwordTooLong()
        if (service.getByUsername(username) != null) {
            return error(Response.Status.CONFLICT, "Username already taken")
        }

        return try {
            service.add(User(username, password))
            Response
                .status(Response.Status.CREATED)
                .build()
        } catch (e: AlreadyExistsException) {
            error(Response.Status.CONFLICT, e.message ?: "Username already taken")
        } catch (e: InvalidNameException) {
            error(Response.Status.CONFLICT, e.message ?: "Username is not a valid username")
        } catch (e: Exception) {
            error(Response.Status.BAD_REQUEST, e.message ?: "Username is not a valid username: ${e.message}")
        }
    }

    /**
     * Partial update: only non-empty fields are applied.
     * Changing the role is reserved to admins, so an owner can't promote themselves.
     */
    @PUT
    @Path("/{id}")
    @RequiresAuth(roles = ["ADMIN"], allowOwner = true)
    @Audited("user.update", target = "user")
    fun updateById(
        @PathParam("id") id: Long,
        changes: User?,
        @Context securityContext: SecurityContext
    ): Response {
        val existing = service.getById(id) ?: return notFound()
        if (changes == null) return error(Response.Status.BAD_REQUEST, "Missing body")

        if (changes.type != null && changes.type != existing.type && !securityContext.isUserInRole("ADMIN")) {
            return error(Response.Status.FORBIDDEN, "Only an admin can change a role")
        }

        val newUsername = changes.username?.trim()
        if (!newUsername.isNullOrEmpty() && newUsername != existing.username) {
            if (service.getByUsername(newUsername) != null) {
                return error(Response.Status.CONFLICT, "Username already taken")
            }
            existing.username = newUsername
        }
        if (!changes.password.isNullOrEmpty()) {
            if (PasswordHasher.isTooLong(changes.password!!)) return passwordTooLong()
            existing.password = changes.password // hashed by the UserService
        }
        if (changes.type != null) existing.type = changes.type
        // Who the person is: "" clears it, null leaves it
        changes.firstName?.let { existing.firstName = it.trim().take(100).ifEmpty { null } }
        changes.lastName?.let { existing.lastName = it.trim().take(100).ifEmpty { null } }
        changes.email?.let { raw ->
            val email = raw.trim().ifEmpty { null }
            if (email != null) {
                if (email.length > 255 || !EMAIL.matches(email)) return error(Response.Status.BAD_REQUEST, "Invalid email address")
                val other = service.getByEmail(email)
                if (other != null && other.id != existing.id) return error(Response.Status.CONFLICT, "Email address already used")
            }
            existing.email = email
        }

        try {
            service.update(existing)
        } catch (e: IllegalStateException) {
            return error(Response.Status.CONFLICT, e.message ?: "The last administrator must stay an administrator")
        }
        return Response.ok(UserDto.from(existing)).build()
    }

    @DELETE
    @Path("/{id}")
    @RequiresAuth(roles = ["ADMIN"], allowOwner = true)
    @Audited("user.delete", target = "user")
    fun removeById(
        @PathParam("id") id: Long
    ): Response {
        val user = service.getById(id) ?: return notFound()
        try {
            service.remove(user)
        } catch (e: IllegalStateException) {
            return error(Response.Status.CONFLICT, e.message ?: "The last administrator can't be deleted")
        }
        return Response.noContent().build()
    }

    @GET
    @Path("/username/{username}")
    @RequiresRole("ADMIN")
    fun getByUsername(
        @PathParam("username") username: String
    ): Response {
        val user = service.getByUsername(username) ?: return notFound()
        return Response.ok(UserDto.from(user)).build()
    }

    /**
     * Accesses of a user: unlimited, or limited to some buildings / floors / rooms and what
     * they contain. An ADMIN reads anyone's, a user their own.
     */
    @GET
    @Path("/{id}/access")
    @RequiresAuth(roles = ["ADMIN"], allowOwner = true)
    fun getAccess(@PathParam("id") id: Long): Response {
        val user = service.getById(id) ?: return notFound()
        return Response.ok(AccessDto.of(user)).build()
    }

    /** Replaces the accesses of a user (ADMIN). An ADMIN account can't be limited. */
    @PUT
    @Path("/{id}/access")
    @RequiresRole("ADMIN")
    @Audited("user.access", target = "user")
    fun setAccess(@PathParam("id") id: Long, request: AccessRequest?): Response {
        val user = service.getById(id) ?: return notFound()
        if (request == null) return error(Response.Status.BAD_REQUEST, "Missing body")
        val rooms = request.elements.map { sid ->
            roomService.getById(sid) ?: return error(Response.Status.BAD_REQUEST, "Unknown element $sid")
        }
        return try {
            access.define(user, request.restricted, rooms)
            Response.ok(AccessDto.of(user)).build()
        } catch (e: IllegalArgumentException) {
            error(Response.Status.BAD_REQUEST, e.message ?: "Invalid accesses")
        }
    }

    /**
     * An admin gives a user a new provisional password (forgotten password, expired provisional
     * one): returned once in clear, stored hashed; the user must replace it at their next login.
     * `?days=` its validity (default THERMOBOX_PROVISIONAL_PASSWORD_DAYS, 7).
     */
    @POST
    @Path("/{id}/provisional-password")
    @RequiresRole("ADMIN")
    @Audited("user.provisional-password", target = "user")
    fun provisionalPassword(@PathParam("id") id: Long, @jakarta.ws.rs.QueryParam("days") days: Int?): Response {
        val user = service.getById(id) ?: return notFound()
        val validity = days?.coerceIn(1, 90)?.let { java.time.Duration.ofDays(it.toLong()) } ?: ProvisionalPasswords.defaultValidity
        val password = ProvisionalPasswords.assign(user, validity)
        service.update(user)
        return Response.ok(ProvisionalPasswordDto(user.id, user.username, password, user.provisionalExpiresAt?.toString())).build()
    }

    private companion object {
        /** Registrations hashing a password at once. */
        val HASHING = Semaphore(4)
        val EMAIL = Regex("""^[^@\s]+@[^@\s]+\.[^@\s.]+$""")
    }

    /** BCrypt only uses the first 72 bytes: refuse rather than silently ignore the rest. */
    private fun passwordTooLong(): Response =
        error(Response.Status.BAD_REQUEST, "password must be at most ${PasswordHasher.MAX_BYTES} bytes")

    private fun notFound(): Response = Response.status(Response.Status.NOT_FOUND).build()

    private fun error(status: Response.Status, message: String, code: String): Response =
        Response.status(status).entity(mapOf("error" to message, "code" to code)).build()

    private fun error(status: Response.Status, message: String): Response =
        Response.status(status).entity(mapOf("error" to message)).build()
}
