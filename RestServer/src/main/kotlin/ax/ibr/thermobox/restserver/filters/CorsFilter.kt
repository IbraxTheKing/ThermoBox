package ax.ibr.thermobox.restserver.filters

import ax.ibr.thermobox.business.security.SecurityLog
import jakarta.annotation.Priority
import jakarta.ws.rs.HttpMethod
import jakarta.ws.rs.Priorities
import jakarta.ws.rs.container.ContainerRequestContext
import jakarta.ws.rs.container.ContainerRequestFilter
import jakarta.ws.rs.container.ContainerResponseContext
import jakarta.ws.rs.container.ContainerResponseFilter
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.ext.Provider

/**
 * CORS, following the [CorsPolicy] of the server. A preflight from an origin or for a method that is
 * not allowed gets 403. Another request from such an origin is answered without the CORS headers, so
 * the browser keeps the answer from the page; it is not refused, since a client served under the
 * name of the server sends its origin too.
 */
@Provider
@Priority(Priorities.AUTHENTICATION - 100)
class CorsFilter(private val policy: CorsPolicy) : ContainerRequestFilter, ContainerResponseFilter {

    constructor() : this(CorsPolicy.instance)

    override fun filter(requestContext: ContainerRequestContext) {
        if (requestContext.method != HttpMethod.OPTIONS) return
        val origin = requestContext.getHeaderString("Origin") ?: return
        val method = requestContext.getHeaderString("Access-Control-Request-Method") ?: return
        val refused = when {
            !policy.allows(origin) -> {
                SecurityLog.warn(
                    "CORS", "the origin ${SecurityLog.clean(origin)} was refused (THERMOBOX_CORS_ALLOWED_ORIGINS)", SecurityLog.clean(origin),
                )
                "Origin not allowed"
            }
            !policy.allowsMethod(method) -> "Method not allowed"
            else -> null
        }
        requestContext.abortWith(
            if (refused == null) Response.noContent().build()
            else Response.status(Response.Status.FORBIDDEN).type(MediaType.APPLICATION_JSON_TYPE).entity(mapOf("error" to refused, "code" to "cors_refused")).build(),
        )
    }

    override fun filter(
        requestContext: ContainerRequestContext,
        responseContext: ContainerResponseContext
    ) {
        val headers = responseContext.headers
        // The answer depends on who asks: a cache must not give one page that of another
        if (!policy.everyOrigin) headers.add("Vary", "Origin")
        val allowed = policy.answer(requestContext.getHeaderString("Origin")) ?: return
        headers.putSingle("Access-Control-Allow-Origin", allowed)
        headers.putSingle("Access-Control-Allow-Methods", policy.methods.joinToString(", "))
        headers.putSingle("Access-Control-Allow-Headers", policy.headers.joinToString(", "))
        headers.putSingle("Access-Control-Expose-Headers", "X-Total-Count, ETag")
        headers.putSingle("Access-Control-Max-Age", "86400")
        if (policy.credentials) headers.putSingle("Access-Control-Allow-Credentials", "true")
    }
}
