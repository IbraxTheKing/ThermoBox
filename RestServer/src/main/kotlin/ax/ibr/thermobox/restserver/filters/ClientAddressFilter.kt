package ax.ibr.thermobox.restserver.filters

import ax.ibr.thermobox.business.security.SecurityLog
import ax.ibr.thermobox.restserver.net.TrustedProxies
import jakarta.annotation.Priority
import jakarta.inject.Inject
import jakarta.inject.Provider as Later
import jakarta.ws.rs.container.ContainerRequestContext
import jakarta.ws.rs.container.ContainerRequestFilter
import jakarta.ws.rs.container.PreMatching
import jakarta.ws.rs.ext.Provider
import org.eclipse.jetty.server.Request
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Before anything else: who the client is ([address]), and the headers of a reverse proxy removed
 * when they do not come from a trusted one ([TrustedProxies]), so that nothing after this reads
 * what a client wrote there itself.
 */
@Provider
@PreMatching
@Priority(1)
class ClientAddressFilter : ContainerRequestFilter {

    @Inject
    private lateinit var jetty: Later<Request>

    override fun filter(context: ContainerRequestContext) {
        val peer = runCatching { (jetty.get().connectionMetaData.remoteSocketAddress as? InetSocketAddress)?.address }.getOrNull()
        val proxies = TrustedProxies.instance
        val headers = context.headers
        val names = headers.keys.filter { it.equals("Forwarded", true) || it.startsWith("X-Forwarded-", true) }
        if (peer != null && proxies.trusts(peer)) {
            fun all(name: String) = names.filter { it.equals(name, true) }.flatMap { headers[it].orEmpty() }
            context.setProperty(PROPERTY, proxies.client(peer, all("Forwarded"), all("X-Forwarded-For")))
            return
        }
        if (peer != null) context.setProperty(PROPERTY, peer)
        if (names.isEmpty()) return
        names.forEach { headers.remove(it) }
        if (peer != null && TrustedProxies.local(peer)) {
            SecurityLog.warn("reverse proxy", "the headers X-Forwarded-* of ${peer.hostAddress} are ignored; if it is your reverse proxy: THERMOBOX_TRUSTED_PROXIES=${peer.hostAddress}", peer.hostAddress)
        }
    }

    companion object {
        private const val PROPERTY = "thermobox.client"

        /** The address of the client of this request. */
        fun address(context: ContainerRequestContext): InetAddress? = context.getProperty(PROPERTY) as? InetAddress
    }
}
