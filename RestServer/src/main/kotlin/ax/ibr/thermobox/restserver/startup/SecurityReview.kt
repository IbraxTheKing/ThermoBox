package ax.ibr.thermobox.restserver.startup

import ax.ibr.thermobox.business.config.ConfigDriver
import ax.ibr.thermobox.business.registration.RegistrationConfig
import ax.ibr.thermobox.business.registration.RegistrationMode
import ax.ibr.thermobox.restserver.filters.CorsPolicy
import ax.ibr.thermobox.restserver.tls.TlsConfig
import java.net.InetAddress

/**
 * What the settings of this server leave open, said at its start with what to change: a 27.1.0
 * updated as it is goes on working, and its administrator learns what production needs.
 * A server that only listens to its own machine (development, or behind a proxy there) is told nothing
 * of its network.
 */
object SecurityReview {

    const val GUIDE = "https://github.com/IbraxTheKing/ThermoBox/wiki/Production"

    fun warnings(tls: TlsConfig, cors: CorsPolicy, registration: RegistrationConfig, driver: ConfigDriver): List<String> = buildList {
        val exposed = !local(tls.host)
        if (exposed && tls.httpEnabled) {
            add("HTTP is open to the network: passwords and tokens travel unencrypted. THERMOBOX_HTTPS_REQUIRED=true serves HTTPS only.")
        }
        if (exposed && cors.everyOrigin) add("Any web page may call the API (CORS *). THERMOBOX_CORS_ALLOWED_ORIGINS=https://… limits it to your client.")
        if (exposed && registration.mode == RegistrationMode.PUBLIC) add("Anyone can create an account (without access to any room). THERMOBOX_REGISTRATION_MODE=invitation, admin or disabled closes it.")
        if (driver.type == ConfigDriver.DriverType.MQTT) {
            val host = driver.mqttUrl.substringAfter("://").substringBefore('/').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
            // A broker of this machine, for a server of this machine: development
            if (driver.mqttUser == null && (exposed || !local(host.trim('[', ']')))) add("The MQTT broker is used without an account: if it accepts anyone, anyone on its network can send false temperatures.")
            if (!driver.encrypted && !local(host.trim('[', ']'))) add("MQTT is not encrypted (${driver.mqttUrl}): ssl://host:8883 encrypts it.")
        }
    }

    private fun local(host: String): Boolean =
        host == "localhost" || (host.any { it == ':' || it.isDigit() } && host.all { it.isDigit() || it in ".:abcdefABCDEF" } && runCatching { InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false))
}
