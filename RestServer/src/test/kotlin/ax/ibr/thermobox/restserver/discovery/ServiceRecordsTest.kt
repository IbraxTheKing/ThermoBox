package ax.ibr.thermobox.restserver.discovery

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress

class ServiceRecordsTest {

    private val server = Announced(
        "ThermoBox atelier", "thermobox-atelier", 8080, listOf(InetAddress.getByName("192.168.1.20") as Inet4Address),
        mapOf("name" to "Siège", "version" to "27.1.0"),
    )

    private fun question(name: String, type: Int, flags: Int = 0, cls: Int = 1): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x12, 0x34, (flags shr 8).toByte(), flags.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
        for (l in name.split('.')) { write(l.length); write(l.toByteArray()) }
        write(0)
        write(byteArrayOf((type shr 8).toByte(), type.toByte(), (cls shr 8).toByte(), cls.toByte()))
    }.toByteArray()

    @Test
    fun `answers what is asked about the service, and only that`() {
        fun asks(name: String, type: Int) = ServiceRecords.concerns(ServiceRecords.read(question(name, type))!!.questions.single(), server)
        assertTrue(asks("_thermobox._tcp.local", ServiceRecords.PTR))
        assertTrue(asks("_ThermoBox._TCP.local", ServiceRecords.ANY))
        assertTrue(asks("_services._dns-sd._udp.local", ServiceRecords.PTR))
        assertTrue(asks("ThermoBox atelier._thermobox._tcp.local", ServiceRecords.SRV))
        assertTrue(asks("thermobox-atelier.local", ServiceRecords.A))
        assertFalse(asks("_http._tcp.local", ServiceRecords.PTR))
        assertFalse(asks("autre._thermobox._tcp.local", ServiceRecords.SRV))
        assertFalse(asks("thermobox-atelier.local", ServiceRecords.TXT))
        assertTrue(ServiceRecords.read(question("a.local", 1, cls = 0x8001))!!.questions.single().unicast)
    }

    @Test
    fun `nonsense is ignored`() {
        val good = question("_thermobox._tcp.local", ServiceRecords.PTR)
        for (n in 0 until good.size) assertNull(ServiceRecords.read(good.copyOf(n)))
        assertNull(ServiceRecords.read(question("_thermobox._tcp.local", ServiceRecords.PTR, flags = 0x8400)))
        // A name that points to itself
        assertNull(ServiceRecords.read(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0xC0.toByte(), 12, 0, 12, 0, 1)))
        assertNull(ServiceRecords.read(ServiceRecords.write(server, 120)))
    }

    @Test
    fun `an answer holds all there is to know`() {
        val a = ServiceRecords.write(server, 120)
        assertEquals(5, a[7].toInt())
        val text = String(a, Charsets.UTF_8)
        for (part in listOf("ThermoBox atelier", "thermobox-atelier", "name=Siège", "version=27.1.0")) assertTrue(part in text, part)
        assertArrayEquals(byteArrayOf(0, 4, 192.toByte(), 168.toByte(), 1, 20), a.copyOfRange(a.size - 6, a.size))
        // To an ordinary socket: its id and its question come back
        val q = ServiceRecords.read(question("_thermobox._tcp.local", ServiceRecords.PTR))!!
        val direct = ServiceRecords.write(server, 10, q)
        assertArrayEquals(byteArrayOf(0x12, 0x34), direct.copyOf(2))
        assertEquals(1, direct[5].toInt())
    }

    @Test
    fun `a label fits in 63 bytes`() {
        assertEquals("ThermoBox a", ServiceRecords.label("ThermoBox a"))
        val long = ServiceRecords.label("é".repeat(60))
        assertEquals(62, long.toByteArray().size)
        assertTrue(ServiceRecords.label("😀".repeat(20)).toByteArray().size <= 63)
    }
}
