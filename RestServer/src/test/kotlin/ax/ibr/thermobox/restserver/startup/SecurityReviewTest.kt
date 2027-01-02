package ax.ibr.thermobox.restserver.startup

import ax.ibr.thermobox.business.config.ConfigDriver
import ax.ibr.thermobox.business.registration.RegistrationConfig
import ax.ibr.thermobox.business.registration.RegistrationMode
import ax.ibr.thermobox.restserver.filters.CorsPolicy
import ax.ibr.thermobox.restserver.tls.TlsConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SecurityReviewTest {

    private val open = ConfigDriver(ConfigDriver.DriverType.MQTT, "tcp://mosquitto:1883")

    @Test
    fun `a 27-1-0 open to its network is told what to change`() {
        val w = SecurityReview.warnings(TlsConfig(host = "0.0.0.0"), CorsPolicy(), RegistrationConfig(), open)
        assertEquals(5, w.size, w.joinToString("\n"))
        for (v in listOf("THERMOBOX_HTTPS_REQUIRED", "THERMOBOX_CORS_ALLOWED_ORIGINS", "THERMOBOX_REGISTRATION_MODE", "ssl://")) assertTrue(w.any { v in it }, v)
    }

    @Test
    fun `nothing for a development machine, nor for production`() {
        for (host in listOf("localhost", "127.0.0.1", "::1")) {
            assertTrue(SecurityReview.warnings(TlsConfig(host = host), CorsPolicy(), RegistrationConfig(), ConfigDriver()).isEmpty())
        }
        val production = SecurityReview.warnings(
            TlsConfig(https = true, required = true, httpEnabled = false, host = "0.0.0.0"), CorsPolicy(setOf("https://client.example.com")),
            RegistrationConfig(RegistrationMode.ADMIN), ConfigDriver(ConfigDriver.DriverType.MQTT, "ssl://mosquitto:8883", "thermobox-server", "x"),
        )
        assertTrue(production.isEmpty(), production.joinToString())
    }
}
