package ax.ibr.thermobox.business.config

import ax.ibr.thermobox.common.config.ServerEnvironment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ServerEnvironmentTest {

    @Test
    fun `a secret is read from its file`(@TempDir dir: Path) {
        val file = Files.writeString(dir.resolve("password"), " tb=€ \n")
        // Empty: how docker-compose.yml passes what was not given
        val env = ServerEnvironment.resolve(mapOf("THERMOBOX_DB_PASSWORD_FILE" to "$file", "THERMOBOX_DB_PASSWORD" to "", "THERMOBOX_MQTT_PASSWORD_FILE" to "", "OTHER_FILE" to "/none"))
        assertEquals(" tb=€ ", env["THERMOBOX_DB_PASSWORD"])
        assertFalse("THERMOBOX_MQTT_PASSWORD" in env)
        assertFalse("OTHER" in env)
    }

    @Test
    fun `a secret that is missing stops the server, without being said`(@TempDir dir: Path) {
        fun refused(env: Map<String, String>) = assertThrows(IllegalStateException::class.java) { ServerEnvironment.resolve(env) }.message!!
        assertTrue("THERMOBOX_JWT_SECRET_FILE" in refused(mapOf("THERMOBOX_JWT_SECRET_FILE" to "$dir/none")))
        refused(mapOf("THERMOBOX_JWT_SECRET_FILE" to "${Files.writeString(dir.resolve("empty"), "\n")}"))
        val file = Files.writeString(dir.resolve("s"), "from-the-file")
        val both = refused(mapOf("THERMOBOX_JWT_SECRET_FILE" to "$file", "THERMOBOX_JWT_SECRET" to "from-the-variable"))
        assertFalse("from-the" in both)
    }

    @Test
    fun `no password in what may be logged`() {
        val env = mapOf("THERMOBOX_MQTT_USER" to "u", "THERMOBOX_MQTT_PASSWORD" to "s3cret", "THERMOBOX_SECRETS_KEY" to "s3cret", "THERMOBOX_GITHUB_TOKEN" to "s3cret")
        for (c in listOf(ConfigDriver.fromEnvironment(env), ax.ibr.thermobox.business.alerts.AlertConfig.fromEnvironment(env), ax.ibr.thermobox.business.update.UpdateConfig.fromEnvironment(env))) {
            assertFalse("s3cret" in c.toString())
        }
    }

    @Test
    fun `an authority is only for an encrypted broker`() {
        assertThrows(IllegalArgumentException::class.java) { ConfigDriver.fromEnvironment(mapOf("THERMOBOX_MQTT_CA" to "/ca.crt")) }
        assertTrue(ConfigDriver.fromEnvironment(mapOf("THERMOBOX_MQTT_CA" to "/ca.crt", "THERMOBOX_MQTT_URL" to "ssl://broker:8883")).encrypted)
    }
}
