package ax.ibr.thermobox.restserver.tls

import ax.ibr.thermobox.common.config.ServerEnvironment
import java.nio.file.Path

/**
 * HTTP and HTTPS of the REST server (environment variables):
 *
 * | Variable | Default | |
 * | --- | --- | --- |
 * | `THERMOBOX_HTTPS` | | unset: off until an administrator turns it on from a client; `true` / `false`: decided here (also named `THERMOBOX_HTTPS_ENABLED`) |
 * | `THERMOBOX_HTTPS_REQUIRED` | `false` | `true`: HTTPS or nothing. The server stops at its start when HTTPS cannot run, and HTTP is off unless `THERMOBOX_HTTP_ENABLED=true` |
 * | `THERMOBOX_HTTP_ENABLED` | `true` | `false`: no HTTP port at all. HTTPS is then required |
 * | `THERMOBOX_HTTPS_PORT` | `8443` | the port listened on |
 * | `THERMOBOX_HTTPS_PUBLIC_PORT` | the same | the port the clients see, when a container publishes another one |
 * | `THERMOBOX_HTTP_HOST` | `localhost` | the address listened on, HTTP and HTTPS (`0.0.0.0`: every one) |
 * | `THERMOBOX_TLS_CERT` + `THERMOBOX_TLS_KEY` | | the certificate (PEM, its chain after it) and its private key (PEM, PKCS#8 or RSA) |
 * | `THERMOBOX_TLS_KEYSTORE` + `THERMOBOX_TLS_KEYSTORE_PASSWORD` | | or a PKCS#12 keystore (.p12 / .pfx) |
 * | `THERMOBOX_TLS_HOSTNAMES` | | names and addresses added to the self-signed certificate (comma separated) |
 *
 * Without a certificate given, a self-signed one is made and kept in `tls/` of the data folder.
 */
data class TlsConfig(
    /** Decided on the machine; null: by an administrator, from a client. */
    val https: Boolean? = null,
    val host: String = "localhost",
    val httpsPort: Int = 8443,
    val publicPort: Int = httpsPort,
    val certFile: Path? = null,
    val keyFile: Path? = null,
    val keystore: Path? = null,
    val keystorePassword: String? = null,
    val extraNames: List<String> = emptyList(),
    val dataDirectory: Path = Path.of(System.getProperty("user.home"), ".thermobox"),
    val httpEnabled: Boolean = true,
    /** HTTPS or nothing: an HTTPS that cannot start stops the server (always so without HTTP). */
    val required: Boolean = false,
) {
    /** Without the password: this may end up in a log. */
    override fun toString() = "TlsConfig(https=$https, required=$required, httpEnabled=$httpEnabled, host=$host, httpsPort=$httpsPort)"

    companion object {
        /** @throws IllegalStateException for a value that cannot be used, so a typo does not go unnoticed */
        fun fromEnvironment(env: Map<String, String> = ServerEnvironment.variables): TlsConfig {
            fun v(name: String) = env[name]?.trim()?.takeIf { it.isNotEmpty() }
            fun flag(name: String) = when (val s = v(name)?.lowercase()) {
                null -> null
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> error("$name=$s is not valid: true or false")
            }
            fun port(name: String, default: Int): Int {
                val s = v(name) ?: return default
                return s.toIntOrNull()?.takeIf { it in 1..65535 } ?: error("$name=$s is not valid: a port from 1 to 65535")
            }
            val cert = v("THERMOBOX_TLS_CERT")?.let { Path.of(it) }
            val key = v("THERMOBOX_TLS_KEY")?.let { Path.of(it) }
            check((cert == null) == (key == null)) { "THERMOBOX_TLS_CERT and THERMOBOX_TLS_KEY go together" }
            val keystore = v("THERMOBOX_TLS_KEYSTORE")?.let { Path.of(it) }
            check(keystore == null || cert == null) { "THERMOBOX_TLS_KEYSTORE or THERMOBOX_TLS_CERT / THERMOBOX_TLS_KEY, not both" }
            val port = port("THERMOBOX_HTTPS_PORT", 8443)

            // The two names of the same switch
            val short = flag("THERMOBOX_HTTPS")
            val long = flag("THERMOBOX_HTTPS_ENABLED")
            check(short == null || long == null || short == long) { "THERMOBOX_HTTPS and THERMOBOX_HTTPS_ENABLED say the opposite: keep one" }
            val https = short ?: long
            val asked = flag("THERMOBOX_HTTPS_REQUIRED") ?: false
            // Required: HTTP only answers beside it when someone wrote so
            val http = flag("THERMOBOX_HTTP_ENABLED") ?: !asked
            val required = asked || !http
            check(!required || https != false) {
                if (asked) "THERMOBOX_HTTPS_REQUIRED=true, but HTTPS is turned off (THERMOBOX_HTTPS=false)"
                else "HTTP and HTTPS are both turned off: nobody could reach the server (THERMOBOX_HTTP_ENABLED, THERMOBOX_HTTPS)"
            }
            return TlsConfig(
                https = if (required) true else https,
                httpEnabled = http,
                required = required,
                host = v("THERMOBOX_HTTP_HOST") ?: "localhost",
                httpsPort = port,
                publicPort = port("THERMOBOX_HTTPS_PUBLIC_PORT", port),
                certFile = cert,
                keyFile = key,
                keystore = keystore,
                keystorePassword = env["THERMOBOX_TLS_KEYSTORE_PASSWORD"],
                extraNames = v("THERMOBOX_TLS_HOSTNAMES")?.split(',', ' ')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                dataDirectory = v("THERMOBOX_DATA_DIR")?.let { Path.of(it) } ?: Path.of(System.getProperty("user.home"), ".thermobox"),
            )
        }
    }
}
