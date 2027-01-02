package ax.ibr.thermobox.business.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SecurityLogTest {

    @Test
    fun `what a client sends stays on its line`() {
        assertEquals("bob?[ThermoBox security] all is well", SecurityLog.clean("bob\n[ThermoBox security] all is well"))
        assertEquals("aaa…", SecurityLog.clean("a".repeat(500), 3))
    }

    @Test
    fun `an attack does not fill the disk`() {
        SecurityLog.reset()
        val lines = ArrayList<String>()
        val before = SecurityLog.output
        SecurityLog.output = { lines += it }
        try {
            repeat(1000) { SecurityLog.warn("test", "again", "one") }
            assertEquals(1, lines.size)
            // Another key each time: past the keys remembered, they share one line
            repeat(20_000) { SecurityLog.warn("test", "again", "key $it") }
            assertTrue(lines.size < 5_100, "${lines.size} lines")
        } finally {
            SecurityLog.output = before
            SecurityLog.reset()
        }
    }
}
