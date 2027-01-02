package ax.ibr.thermobox.business.registration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class RegistrationTest {

    private fun ip(a: String) = InetAddress.getByName(a)

    @Test
    fun `the settings, and a typo that does not leave the door open`() {
        assertEquals(RegistrationMode.PUBLIC, RegistrationConfig.fromEnvironment(emptyMap()).mode)
        assertEquals(RegistrationMode.INVITATION, RegistrationConfig.fromEnvironment(mapOf("THERMOBOX_REGISTRATION_MODE" to " Invitation ")).mode)
        assertEquals(RegistrationConfig(), RegistrationConfig.fromEnvironment(mapOf("THERMOBOX_REGISTRATION_MODE" to "", "THERMOBOX_REGISTRATION_MAX_PER_IP" to "")))
        assertThrows(IllegalStateException::class.java) { RegistrationConfig.fromEnvironment(mapOf("THERMOBOX_REGISTRATION_MODE" to "disable")) }
        assertThrows(IllegalStateException::class.java) { RegistrationConfig.fromEnvironment(mapOf("THERMOBOX_REGISTRATION_MAX_PER_IP" to "-1")) }
    }

    @Test
    fun `so many per address, then in all, over the period`() {
        var now = 0L
        val limiter = RegistrationLimiter(RegistrationConfig(maxPerAddress = 2, maxTotal = 5, window = Duration.ofMinutes(10))) { now }
        assertNull(limiter.attempt(ip("10.0.0.1")))
        assertNull(limiter.attempt(ip("10.0.0.1")))
        assertEquals(Duration.ofMinutes(10), limiter.attempt(ip("10.0.0.1")))
        // The addresses of one /64 are one customer; the next /64 is another
        assertNull(limiter.attempt(ip("2001:db8::1")))
        assertNull(limiter.attempt(ip("2001:db8::2")))
        assertNotNull(limiter.attempt(ip("2001:db8::3")))
        assertNull(limiter.attempt(ip("2001:db8:0:1::3")))
        assertNotNull(limiter.attempt(ip("10.0.0.9")), "5 in all")
        now = Duration.ofMinutes(10).toNanos()
        assertNull(limiter.attempt(ip("10.0.0.1")))
    }

    @Test
    fun `0 is no limit`() {
        val limiter = RegistrationLimiter(RegistrationConfig(maxPerAddress = 0, maxTotal = 0))
        repeat(1000) { assertNull(limiter.attempt(ip("10.0.0.1"))) }
    }

    @Test
    fun `an invitation is good once, until it expires`(@TempDir dir: Path) {
        var now = Instant.parse("2027-01-02T10:00:00Z")
        val invitations = Invitations(dir.resolve("invitations")) { now }
        assertTrue(invitations.list().isEmpty())
        val (made, code) = invitations.create(Duration.ofDays(7), " Accueil ", "admin")
        assertEquals("Accueil", made.note)
        assertEquals(listOf(made), invitations.list())
        // The folder does not give the code away
        Files.walk(dir).use { all -> all.forEach { assertFalse(code in it.toString()); if (Files.isRegularFile(it)) assertFalse(code in Files.readString(it)) } }

        assertNull(invitations.take(null))
        assertNull(invitations.take("../../etc/passwd"))
        assertNull(invitations.take(made.id))
        assertEquals(made, invitations.take(" $code "))
        assertNull(invitations.take(code))
        invitations.giveBack(made)
        assertEquals(made, invitations.take(code))

        val (_, late) = invitations.create(Duration.ofDays(1), null, null)
        now = now.plus(Duration.ofDays(1))
        assertNull(invitations.take(late))
        assertTrue(invitations.list().isEmpty())
        assertFalse(invitations.remove("../x"))
        assertThrows(IllegalArgumentException::class.java) { invitations.create(Duration.ofDays(400), null, null) }
    }

    @Test
    fun `asked for at the same time, an invitation goes to one`(@TempDir dir: Path) {
        val pool = Executors.newFixedThreadPool(8)
        try {
            repeat(20) {
                val (_, code) = Invitations(dir).create(Duration.ofDays(1), null, null)
                // As many servers sharing the folder
                val taken = pool.invokeAll((1..8).map { Callable { Invitations(dir).take(code) } }).count { it.get() != null }
                assertEquals(1, taken)
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
