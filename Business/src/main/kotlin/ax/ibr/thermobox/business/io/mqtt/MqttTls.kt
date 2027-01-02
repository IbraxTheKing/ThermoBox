package ax.ibr.thermobox.business.io.mqtt

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/** TLS towards a broker whose certificate comes from an authority of one's own. */
internal object MqttTls {

    /**
     * Connections that only accept the certificates signed by those of [ca] (PEM).
     * @throws IllegalStateException the file cannot be read or holds no certificate
     */
    fun trusting(ca: Path): SSLSocketFactory {
        val certificates = try {
            Files.newInputStream(ca).buffered().use { CertificateFactory.getInstance("X.509").generateCertificates(it) }
        } catch (e: Exception) {
            throw IllegalStateException("THERMOBOX_MQTT_CA: $ca cannot be read (${e.javaClass.simpleName})", e)
        }
        check(certificates.isNotEmpty()) { "THERMOBOX_MQTT_CA: no certificate in $ca" }
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            certificates.forEachIndexed { i, c -> setCertificateEntry("ca$i", c) }
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        return SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }.socketFactory
    }
}
