package ax.ibr.thermobox.restserver.tls

import java.nio.file.Path

/**
 * HTTPS of the REST server, beside HTTP which always answers (environment variables):
 *
 * | Variable | Default | |
 * | --- | --- | --- |
 * | `THERMOBOX_HTTPS` | | unset: off until an administrator turns it on from a client; `true` / `false`: decided here |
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
) {
    companion object {
        /** @throws IllegalStateException for a value that cannot be used, so a typo does not go unnoticed */
        fun fromEnvironment(env: Map<String, String> = System.getenv()): TlsConfig {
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
            return TlsConfig(
                https = flag("THERMOBOX_HTTPS"),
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
