package ax.ibr.thermobox.restserver.health

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ServerHealthTest {

    private var database = true
    private var https = Health.OFF
    private var mqtt = Health.OFF
    private var now = 0L
    private var asked = 0
    private val health = ServerHealth({ asked++; database }, { https }, { mqtt }, { now })

    @Test
    fun `ready once started, with its database and the HTTPS it must have`() {
        assertFalse(health.ready())
        health.started = true
        assertTrue(health.ready())
        https = Health.DOWN
        assertFalse(health.ready())
        https = Health.UP
        // The broker is down: the clients still work, and /health says it
        mqtt = Health.DOWN
        assertTrue(health.ready())
        assertEquals(Health.DOWN, health.components()["mqtt"])
    }

    @Test
    fun `the database is not asked each time`() {
        health.started = true
        repeat(100) { assertTrue(health.ready()) }
        assertEquals(1, asked)
        database = false
        now += 4_000_000_000L
        assertFalse(health.ready())
        assertEquals(2, asked)
    }

    @Test
    fun `a database that hangs is down`() {
        val h = ServerHealth({ Thread.sleep(20_000); true }, { Health.OFF }, { Health.OFF }).apply { started = true }
        val start = System.nanoTime()
        assertFalse(h.ready())
        assertTrue(System.nanoTime() - start < 8_000_000_000L)
    }
}
