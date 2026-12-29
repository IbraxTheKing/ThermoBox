package ax.ibr.thermobox.restserver.discovery

import java.io.ByteArrayOutputStream
import java.net.Inet4Address

/** What is announced: this server, for one network card. */
data class Announced(
    /** « ThermoBox atelier »: unique on the network, one per machine and port. */
    val instance: String,
    /** « thermobox-atelier », without .local */
    val host: String,
    val port: Int,
    val addresses: List<Inet4Address>,
    val text: Map<String, String>,
)

/**
 * The few DNS messages a service announced on the local network needs (mDNS, RFC 6762, and DNS-SD,
 * RFC 6763): reads the questions, writes one answer with all there is to know (PTR, SRV, TXT, A).
 */
object ServiceRecords {
    const val SERVICE = "_thermobox._tcp.local"
    private const val ALL_SERVICES = "_services._dns-sd._udp.local"
    const val A = 1
    const val PTR = 12
    const val TXT = 16
    const val SRV = 33
    const val ANY = 255

    /** [unicast]: the asker wants the answer for itself (QU). */
    data class Question(val name: List<String>, val type: Int, val unicast: Boolean)

    class Query(val id: Int, val questions: List<Question>)

    /** The questions of [packet]; null when it is not a question (an answer, or nonsense). */
    fun read(packet: ByteArray): Query? = try {
        fun u16(i: Int) = ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
        val count = u16(4)
        if (u16(2) and 0x8000 != 0 || count !in 1..50) null
        else {
            var at = 12
            val out = ArrayList<Question>()
            repeat(count) {
                val (name, next) = name(packet, at)
                out += Question(name, u16(next), u16(next + 2) and 0x8000 != 0)
                at = next + 4
            }
            Query(u16(0), out)
        }
    } catch (_: IndexOutOfBoundsException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** The labels at [start], and where what follows them begins. */
    private fun name(p: ByteArray, start: Int): Pair<List<String>, Int> {
        val labels = ArrayList<String>()
        var at = start
        var end = -1
        var jumps = 0
        while (true) {
            val n = p[at].toInt() and 0xFF
            when {
                n == 0 -> return labels to (if (end < 0) at + 1 else end)
                n >= 0xC0 -> {
                    require(++jumps < 20) { "Loop" }
                    if (end < 0) end = at + 2
                    at = ((n and 0x3F) shl 8) or (p[at + 1].toInt() and 0xFF)
                }
                n > 63 -> throw IllegalArgumentException("Bad label")
                else -> {
                    labels += String(p, at + 1, n, Charsets.UTF_8)
                    require(labels.size < 40) { "Too long" }
                    at += n + 1
                }
            }
        }
    }

    private fun labels(name: String) = name.split('.')
    private fun same(a: List<String>, b: List<String>) = a.size == b.size && a.indices.all { a[it].equals(b[it], ignoreCase = true) }

    /** Whether [q] is about [s]. */
    fun concerns(q: Question, s: Announced): Boolean = when {
        same(q.name, labels(SERVICE)) || same(q.name, labels(ALL_SERVICES)) -> q.type == PTR || q.type == ANY
        same(q.name, listOf(s.instance) + labels(SERVICE)) -> q.type in setOf(SRV, TXT, ANY)
        same(q.name, listOf(s.host, "local")) -> q.type == A || q.type == ANY
        else -> false
    }

    /**
     * All about [s]. [ttl] 0: it is leaving. [to]: the question answered one to one to an asker that
     * does not listen on the mDNS port (its id and its questions are given back).
     */
    fun write(s: Announced, ttl: Int, to: Query? = null): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v shr 8); out.write(v) }
        fun name(l: List<String>) {
            for (x in l) x.toByteArray().let { out.write(it.size); out.write(it) }
            out.write(0)
        }
        fun record(name: List<String>, type: Int, unique: Boolean, data: ByteArray) {
            name(name)
            u16(type)
            // The top bit: « forget the older ones », not said to an ordinary DNS asker
            u16(if (unique && to == null) 0x8001 else 1)
            u16(ttl ushr 16); u16(ttl and 0xFFFF)
            u16(data.size)
            out.write(data)
        }
        fun bytes(block: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(block).toByteArray()
        fun ByteArrayOutputStream.labels(l: List<String>) {
            for (x in l) x.toByteArray().let { write(it.size); write(it) }
            write(0)
        }

        val service = labels(SERVICE)
        val instance = listOf(s.instance) + service
        val host = listOf(s.host, "local")
        u16(to?.id ?: 0)
        u16(0x8400)
        u16(to?.questions?.size ?: 0)
        u16(4 + s.addresses.size)
        u16(0); u16(0)
        to?.questions?.forEach { name(it.name); u16(it.type); u16(1) }
        record(labels(ALL_SERVICES), PTR, false, bytes { labels(service) })
        record(service, PTR, false, bytes { labels(instance) })
        record(instance, SRV, true, bytes { write(0); write(0); write(0); write(0); write(s.port shr 8); write(s.port); labels(host) })
        record(instance, TXT, true, bytes {
            for ((k, v) in s.text) "$k=$v".toByteArray().let { b -> val n = minOf(b.size, 255); write(n); write(b, 0, n) }
            if (s.text.isEmpty()) write(0)
        })
        for (a in s.addresses) record(host, A, true, a.address)
        return out.toByteArray()
    }

    /** [text] as one DNS label: 63 bytes at most, whole characters. */
    fun label(text: String): String {
        var t = text
        while (t.toByteArray().size > 63) t = t.dropLast(if (t.last().isLowSurrogate()) 2 else 1)
        return t
    }
}
