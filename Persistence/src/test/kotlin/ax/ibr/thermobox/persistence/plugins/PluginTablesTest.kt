package ax.ibr.thermobox.persistence.plugins

import ax.ibr.thermobox.persistence.jdbc.JdbcDatabase
import ax.ibr.thermobox.persistence.jdbc.query
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PluginTablesTest {

    private val weather = PluginTable(
        "weather",
        listOf(PluginColumn("room", PluginColumnType.INTEGER), PluginColumn("at", PluginColumnType.DATETIME), PluginColumn("temperature", PluginColumnType.NUMBER), PluginColumn("sky", PluginColumnType.STRING)),
        listOf(listOf("room", "at")),
    )

    @Test
    fun `each plugin has tables of its own, named after its id and a hash of it`() {
        val a = PluginTables.prefix("ax.ibr.weather")
        assertTrue(a.matches(Regex("plg_ax_ibr_weather_[0-9a-f]{8}_")), a)
        // Ids that read the same once made safe never share their tables
        assertNotEquals(PluginTables.prefix("ax.ibr-weather"), PluginTables.prefix("ax.ibr.weather"))
        assertTrue(PluginTables.prefix("org.example.a-very-long-plugin-name-indeed").length <= 4 + 20 + 1 + 8 + 1)
    }

    @Test
    fun `table and column names are checked, and so are the values`() {
        assertThrows<IllegalArgumentException> { PluginTables(NO_DB, "a.b", listOf(PluginTable("Weather; DROP", weather.columns))) }
        assertThrows<IllegalArgumentException> { PluginTables(NO_DB, "a.b", listOf(PluginTable("w", listOf(PluginColumn("id", PluginColumnType.STRING))))) }
        assertThrows<IllegalArgumentException> { PluginTables(NO_DB, "a.b", listOf(PluginTable("w", listOf(PluginColumn("x`y", PluginColumnType.STRING))))) }
        assertThrows<IllegalArgumentException> { PluginTables(NO_DB, "a.b", listOf(PluginTable("w", listOf(PluginColumn("t", PluginColumnType.TEXT)), listOf(listOf("t"))))) }
        val t = PluginTables(NO_DB, "a.b", listOf(weather))
        // An undeclared table or column is refused before any SQL
        assertThrows<IllegalArgumentException> { t.insert("user", mapOf("username" to "x")) }
        assertThrows<IllegalArgumentException> { t.insert("weather", mapOf("password" to "x")) }
        assertThrows<IllegalArgumentException> { t.find("weather", listOf(PluginCondition("room", "; DELETE", 1))) }
        assertThrows<IllegalArgumentException> { t.find("weather", emptyList(), orderBy = listOf("room; DROP TABLE user")) }
        assertThrows<IllegalArgumentException> { t.insert("weather", mapOf("room" to "five")) }
    }

    @Test
    fun `rows are added, found, changed, counted and removed, in the plugin's tables only`() {
        val db = database()
        val t = PluginTables(db, "ax.ibr.test-plugin", listOf(weather))
        t.dropAll()
        t.ensure()
        t.ensure() // twice: nothing changes
        val id = t.insert("weather", mapOf("room" to 5, "at" to "2026-12-19T20:00:00", "temperature" to 4.5, "sky" to "50% cloudy_ish"))
        t.insert("weather", mapOf("room" to 6, "at" to "2026-12-19T21:00:00", "temperature" to 3.0))
        assertEquals(2L, t.count("weather", emptyList()))
        val five = t.find("weather", listOf(PluginCondition("room", "eq", 5))).single()
        assertEquals(id, five["id"])
        assertEquals(4.5, five["temperature"])
        // Kept and given back in UTC
        assertEquals("2026-12-19T20:00:00Z", five["at"])
        assertEquals("2026-12-19T19:00:00Z", t.find("weather", listOf(PluginCondition("room", "eq", 5))).single().let {
            t.update("weather", listOf(PluginCondition("id", "eq", id)), mapOf("at" to "2026-12-19T20:00:00+01:00"))
            t.find("weather", listOf(PluginCondition("id", "eq", id))).single()["at"]
        })
        // % and _ are searched as they are
        assertEquals(1, t.find("weather", listOf(PluginCondition("sky", "like", "% cloudy_"))).size)
        assertEquals(0, t.find("weather", listOf(PluginCondition("sky", "like", "%%"))).size)
        assertEquals(listOf(6L, 5L), t.find("weather", listOf(PluginCondition("room", "in", listOf(5, 6))), orderBy = listOf("-at")).map { it["room"] })
        assertEquals(1, t.update("weather", listOf(PluginCondition("room", "eq", 6)), mapOf("temperature" to 2.5)))
        assertEquals(2.5, t.find("weather", listOf(PluginCondition("room", "eq", 6))).single()["temperature"])
        assertEquals(1, t.delete("weather", listOf(PluginCondition("at", "lt", "2026-12-19T20:30:00Z"))))
        assertEquals(1L, t.count("weather", emptyList()))

        // A new version adds a column: the rows are kept
        val v2 = PluginTables(db, "ax.ibr.test-plugin", listOf(weather.copy(columns = weather.columns + PluginColumn("wind", PluginColumnType.NUMBER))))
        v2.ensure()
        assertEquals(1L, v2.count("weather", emptyList()))
        v2.insert("weather", mapOf("room" to 7, "wind" to 12))

        v2.dropAll()
        val left = db.read { cx ->
            cx.query("SELECT COUNT(*) AS n FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME LIKE 'plg\\_ax\\_ibr\\_test\\_plugin%'") { it.getLong("n") }.first()
        }
        assertEquals(0L, left)
        // The tables of ThermoBox are still there
        assertEquals(1L, db.read { cx -> cx.query("SELECT COUNT(*) AS n FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'room'") { it.getLong("n") }.first() })
    }

    @AfterEach
    fun close() {
        shared?.close()
        shared = null
    }

    private var shared: JdbcDatabase? = null

    private fun database(): JdbcDatabase {
        val env = System.getenv()
        val url = env["THERMOBOX_TEST_DB_URL"]
        assumeTrue(url != null, "THERMOBOX_TEST_DB_URL not set: JDBC tests skipped")
        if (ax.ibr.thermobox.persistence.migration.DatabaseMigrations.enabled()) {
            ax.ibr.thermobox.persistence.migration.DatabaseMigrations.migrate(url!!, env["THERMOBOX_TEST_DB_USER"] ?: "root", env["THERMOBOX_TEST_DB_PASSWORD"] ?: "")
        }
        return JdbcDatabase(url!!, env["THERMOBOX_TEST_DB_USER"] ?: "root", env["THERMOBOX_TEST_DB_PASSWORD"] ?: "").also { shared = it }
    }

    private companion object {
        // Never connected: the checks refuse before any SQL
        val NO_DB = JdbcDatabase("jdbc:mysql://127.0.0.1:1/none", "none", "none", maxOpen = 1)
    }
}
