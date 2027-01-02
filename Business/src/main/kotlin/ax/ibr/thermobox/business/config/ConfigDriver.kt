package ax.ibr.thermobox.business.config

import ax.ibr.thermobox.common.config.ServerEnvironment
import java.nio.file.Path

/**
 * Where measures come from, from the environment:
 * - `THERMOBOX_DRIVER`: `mqtt` (default since 27.1.1, real devices) or `simulated` (test mode: fake
 *   devices, invented temperatures; `simule`, the former value, is still accepted)
 * - `THERMOBOX_MQTT_URL` : broker, `tcp://localhost:1883` by default (`ssl://…` for TLS)
 * - `THERMOBOX_MQTT_USER` / `THERMOBOX_MQTT_PASSWORD` : optional broker credentials
 * - `THERMOBOX_MQTT_CA` : the authority (PEM) of the broker's certificate, when it is not a public
 *   one: only certificates it signed are accepted then, under the name of the URL
 *
 * An unknown value stops the server at startup rather than silently falling back to fake data.
 */
data class ConfigDriver(
    val type: DriverType = DriverType.MQTT,
    val mqttUrl: String = MQTT_URL,
    val mqttUser: String? = null,
    val mqttPassword: String? = null,
    val mqttCa: Path? = null,
) {
    /** What goes to the broker is encrypted. */
    val encrypted: Boolean get() = mqttUrl.startsWith("ssl://") || mqttUrl.startsWith("wss://")

    /** Without the password: this may end up in a log. */
    override fun toString() = "ConfigDriver(type=$type, mqttUrl=$mqttUrl, mqttUser=$mqttUser, mqttCa=$mqttCa)"

    enum class DriverType { SIMULATED, MQTT }

    init {
        require(Regex("""(tcp|ssl|ws|wss)://[^\s/]+(:\d+)?/?""").matches(mqttUrl)) {
            "Invalid THERMOBOX_MQTT_URL: $mqttUrl (expected tcp://host:port or ssl://host:port)"
        }
        // Otherwise one would believe the broker checked while nothing is
        require(mqttCa == null || encrypted) { "THERMOBOX_MQTT_CA needs an encrypted THERMOBOX_MQTT_URL (ssl://host:8883)" }
    }

    companion object {
        const val MQTT_URL = "tcp://localhost:1883"

        fun fromEnvironment(env: Map<String, String> = ServerEnvironment.variables): ConfigDriver {
            fun v(name: String) = env[name]?.trim()?.takeIf { it.isNotEmpty() }
            val type = when (v("THERMOBOX_DRIVER")?.lowercase()) {
                // Never invented temperatures without someone asking for them
                null, "mqtt" -> DriverType.MQTT
                "simule", "simulé", "simulated", "simulation" -> DriverType.SIMULATED
                else -> throw IllegalArgumentException("Invalid THERMOBOX_DRIVER: ${v("THERMOBOX_DRIVER")} (mqtt, or simulated to test without devices)")
            }
            return ConfigDriver(
                type = type,
                mqttUrl = v("THERMOBOX_MQTT_URL") ?: MQTT_URL,
                mqttUser = v("THERMOBOX_MQTT_USER"),
                mqttPassword = env["THERMOBOX_MQTT_PASSWORD"]?.takeIf { it.isNotEmpty() },
                mqttCa = v("THERMOBOX_MQTT_CA")?.let { Path.of(it) },
            )
        }
    }
}
