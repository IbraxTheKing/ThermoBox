package ax.ibr.thermobox.restserver.net

import ax.ibr.thermobox.common.config.ServerEnvironment
import java.net.Inet4Address
import java.net.InetAddress

/** A network, `172.18.0.0/16` or `fd00::/8`; an address alone is a network of one. */
class Network private constructor(private val address: ByteArray, private val bits: Int) {

    operator fun contains(a: InetAddress): Boolean {
        val b = a.address
        if (b.size != address.size) return false
        for (i in 0 until bits) {
            val mask = 0x80 ushr (i % 8)
            if ((b[i / 8].toInt() and mask) != (address[i / 8].toInt() and mask)) return false
        }
        return true
    }

    companion object {
        /** @throws IllegalArgumentException */
        fun parse(text: String): Network {
            val address = literal(text.substringBefore('/')) ?: throw IllegalArgumentException("$text is not an address or a network")
            val size = address.address.size * 8
            val bits = if ('/' in text) text.substringAfter('/').toIntOrNull()?.takeIf { it in 0..size } ?: throw IllegalArgumentException("$text is not a network") else size
            return Network(address.address, bits)
        }

        private val V4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        private val V6 = Regex("^[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*$")

        /** An address written as such; never a name: nothing is asked to the DNS. */
        fun literal(text: String): InetAddress? {
            val t = text.trim()
            if (!V4.matches(t) && !V6.matches(t)) return null
            return runCatching { InetAddress.getByName(t) }.getOrNull()
        }
    }
}

/**
 * The reverse proxies whose `Forwarded` and `X-Forwarded-*` headers are believed
 * (`THERMOBOX_TRUSTED_PROXIES`: addresses and networks, comma separated). Only those of this machine
 * by default: anyone can write these headers, so believing them from a client would let it choose
 * its own address, and get around the limits per address.
 */
class TrustedProxies(private val networks: List<Network>) {

    fun trusts(a: InetAddress): Boolean = networks.any { a in it }

    /**
     * The address of the client, [peer] being the one connected. From a trusted proxy, the last
     * address of the list that is not itself a trusted proxy: what is before it was written by the
     * client, and proves nothing.
     */
    fun client(peer: InetAddress, forwarded: List<String>, forwardedFor: List<String>): InetAddress {
        if (!trusts(peer)) return peer
        val chain = if (forwarded.isNotEmpty()) forwarded.flatMap { it.split(',') }.map { element(it) }
        else forwardedFor.flatMap { it.split(',') }.map { address(it) }
        var client = peer
        for (a in chain.asReversed()) {
            // Unreadable (« unknown », a name): what the last proxy of the chain is known for stays
            client = a ?: return client
            if (!trusts(client)) return client
        }
        return client
    }

    /** `for="[2001:db8::1]:4711";proto=https` → the address. */
    private fun element(text: String): InetAddress? = text.split(';').map { it.trim() }
        .firstOrNull { it.startsWith("for=", ignoreCase = true) }?.substring(4)?.trim('"')?.let { address(it) }

    private fun address(text: String): InetAddress? {
        val t = text.trim()
        return when {
            t.startsWith("[") -> Network.literal(t.substring(1).substringBefore(']'))
            t.count { it == ':' } == 1 -> Network.literal(t.substringBefore(':'))
            else -> Network.literal(t)
        }
    }

    companion object {
        /** @throws IllegalStateException for a value that cannot be used */
        fun fromEnvironment(env: Map<String, String> = ServerEnvironment.variables): TrustedProxies {
            val given = env["THERMOBOX_TRUSTED_PROXIES"]?.split(',', ' ')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val networks = (given + listOf("127.0.0.0/8", "::1")).map {
                try { Network.parse(it) } catch (e: IllegalArgumentException) { error("THERMOBOX_TRUSTED_PROXIES: ${e.message}") }
            }
            return TrustedProxies(networks)
        }

        val instance: TrustedProxies by lazy { fromEnvironment() }

        /** On the local network, where a reverse proxy that was not declared may be. */
        fun local(a: InetAddress) = a.isSiteLocalAddress || (a !is Inet4Address && (a.address[0].toInt() and 0xfe) == 0xfc)
    }
}
