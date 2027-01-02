package ax.ibr.thermobox.restserver.discovery

import ax.ibr.thermobox.common.config.ServerEnvironment
import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.restserver.branding.ServerName
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.StandardProtocolFamily
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector

/**
 * Makes the server known on the local network (mDNS / DNS-SD, service `_thermobox._tcp`), for the
 * clients to list it instead of asking for its address. It only answers those who ask, with the
 * name of the server, its version, its address and its HTTP port: what GET /api/v2/server says to
 * anyone.
 *
 * Nothing is announced when the server only listens to its own machine (THERMOBOX_HTTP_HOST), nor
 * with `THERMOBOX_DISCOVERY=false`. A Docker container on its own network cannot be heard: the
 * image turns it off, `network_mode: host` allows it.
 *
 * One thread, asleep until someone asks; no library. The network cards are looked at again every
 * minute (a cable plugged in later, another address).
 */
class NetworkAnnouncer(
    private val port: Int,
    private val listensOn: String,
    private val name: () -> String? = { ServerName.instance.get() },
    private val version: String = BuildInfo.text,
    /** [port] only speaks HTTPS: no HTTP on this server. */
    private val httpsOnly: Boolean = false,
) {
    private class Card(val key: String, val network: NetworkInterface, val addresses: List<Inet4Address>, val channel: DatagramChannel) {
        var lastSent = 0L
    }

    private val machine: String = (runCatching { InetAddress.getLocalHost().hostName }.getOrNull() ?: "server").substringBefore('.').ifEmpty { "server" }
    private val group = InetAddress.getByName(GROUP)
    private val everyone = InetSocketAddress(group, PORT)

    @Volatile private var selector: Selector? = null
    @Volatile private var stopping = false
    private var thread: Thread? = null
    private val cards = LinkedHashMap<String, Card>()

    fun start() {
        val here = listensOn == "localhost" || runCatching { InetAddress.getByName(listensOn).isLoopbackAddress }.getOrDefault(false)
        if (here || ServerEnvironment.variables["THERMOBOX_DISCOVERY"]?.trim()?.lowercase() in setOf("false", "0", "no", "off")) return
        thread = Thread(::run, "network-announcer").apply { isDaemon = true; start() }
    }

    /** Says goodbye: the clients take it off their list at once. */
    fun stop() {
        stopping = true
        selector?.wakeup()
        runCatching { thread?.join(1000) }
    }

    fun describe(addresses: List<Inet4Address>): Announced {
        val suffix = if (port == (if (httpsOnly) 8443 else 8080)) "" else " $port"
        return Announced(
            instance = ServiceRecords.label("ThermoBox $machine$suffix"),
            // A name of its own: machine.local may already be announced by the system
            host = ServiceRecords.label("thermobox-" + machine.lowercase().replace(Regex("[^a-z0-9-]"), "-")),
            port = port,
            addresses = addresses,
            text = linkedMapOf("name" to (name() ?: ""), "version" to version, "api" to "v2").also { if (httpsOnly) it["scheme"] = "https" },
        )
    }

    private fun run() {
        try {
            Selector.open().use { s ->
                selector = s
                refresh(s)
                var looked = System.nanoTime()
                val buffer = ByteBuffer.allocate(9000)
                while (!stopping) {
                    s.select(LOOK_EVERY_MS)
                    for (k in s.selectedKeys().toList()) runCatching { if (k.isValid) receive(k.attachment() as Card, buffer) }
                    s.selectedKeys().clear()
                    if (System.nanoTime() - looked > LOOK_EVERY_MS * 1_000_000) {
                        refresh(s)
                        looked = System.nanoTime()
                    }
                }
                for (c in cards.values) {
                    send(c, ServiceRecords.write(describe(c.addresses), 0))
                    runCatching { c.channel.close() }
                }
            }
        } catch (e: Exception) {
            System.err.println("ThermoBox: not announced on the local network: ${e.message}")
        }
    }

    /** Follows the network cards: one channel for each that has an IPv4 address and can multicast. */
    private fun refresh(s: Selector) {
        val now = runCatching { NetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())
            .filter { n -> runCatching { n.isUp && !n.isLoopback && n.supportsMulticast() && !n.isPointToPoint }.getOrDefault(false) }
            .mapNotNull { n ->
                val a = n.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { listensOn == "0.0.0.0" || listensOn == "::" || it.hostAddress == listensOn }
                if (a.isEmpty()) null else "${n.name} ${a.joinToString { it.hostAddress }}" to (n to a)
            }.toMap()
        for (gone in cards.keys - now.keys) cards.remove(gone)?.let { runCatching { it.channel.close() } }
        for ((key, card) in now) {
            if (key in cards) continue
            runCatching {
                val (network, addresses) = card
                val ch = DatagramChannel.open(StandardProtocolFamily.INET)
                try {
                    // The port is shared with the responder of the system (Avahi, Bonjour, Windows)
                    ch.setOption(StandardSocketOptions.SO_REUSEADDR, true)
                    if (StandardSocketOptions.SO_REUSEPORT in ch.supportedOptions()) ch.setOption(StandardSocketOptions.SO_REUSEPORT, true)
                    ch.bind(InetSocketAddress(PORT))
                    ch.setOption(StandardSocketOptions.IP_MULTICAST_IF, network)
                    ch.setOption(StandardSocketOptions.IP_MULTICAST_TTL, 255)
                    ch.join(group, network)
                    ch.configureBlocking(false)
                    val c = Card(key, network, addresses, ch)
                    ch.register(s, SelectionKey.OP_READ, c)
                    cards[key] = c
                    // Those already looking learn of it without asking again
                    send(c, ServiceRecords.write(describe(addresses), TTL))
                } catch (e: Exception) {
                    ch.close()
                    throw e
                }
            }.onFailure { if (failed.add(key)) System.err.println("ThermoBox: not announced on $key: ${it.message}") }
        }
    }

    /** The cards whose failure was already said. */
    private val failed = HashSet<String>()

    private fun receive(c: Card, buffer: ByteBuffer) {
        while (true) {
            buffer.clear()
            val from = c.channel.receive(buffer) as? InetSocketAddress ?: return
            buffer.flip()
            val query = ServiceRecords.read(ByteArray(buffer.remaining()).also { buffer.get(it) }) ?: continue
            val about = describe(c.addresses)
            val asked = query.questions.filter { ServiceRecords.concerns(it, about) }
            if (asked.isEmpty()) continue
            if (from.port != PORT) {
                // An asker that only has an ordinary socket: answered directly, in its own terms
                runCatching { c.channel.send(ByteBuffer.wrap(ServiceRecords.write(about, SHORT_TTL, query)), from) }
                continue
            }
            if (asked.all { it.unicast }) runCatching { c.channel.send(ByteBuffer.wrap(ServiceRecords.write(about, TTL)), from) }
            val now = System.nanoTime()
            // At most once a second to everyone: those who ask together share the answer
            if (now - c.lastSent < 1_000_000_000L) continue
            c.lastSent = now
            send(c, ServiceRecords.write(about, TTL))
        }
    }

    private fun send(c: Card, bytes: ByteArray) {
        runCatching { c.channel.send(ByteBuffer.wrap(bytes), everyone) }
    }

    companion object {
        private const val GROUP = "224.0.0.251"
        private const val PORT = 5353
        private const val TTL = 120
        private const val SHORT_TTL = 10
        private const val LOOK_EVERY_MS = 60_000L
    }
}
