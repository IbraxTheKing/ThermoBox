package ax.ibr.thermobox.business.plugins

import ax.ibr.thermobox.business.alerts.SafeUrl
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.ArrayDeque

/** The answer of a site to a plugin. */
data class PluginHttpResponse(val status: Int, val headers: Map<String, String>, val body: String)

/**
 * The Internet as a plugin sees it: only the sites the administrator approved for it, in HTTPS,
 * never an address of the local network (the server's own, a box, a router: SafeUrl), without
 * following redirections (they could lead elsewhere), with a time limit, a size limit and at most
 * [perMinute] requests a minute.
 */
class PluginHttp(
    private val pluginId: String,
    private val approved: () -> List<String>,
    private val perMinute: Int = 60,
    private val client: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(5))
        .build(),
) {
    private val recent = ArrayDeque<Long>()

    /** @throws IllegalArgumentException when the plugin may not reach [url] */
    fun check(url: String): URI {
        val uri = SafeUrl.check(url, allowPrivate = false)
        require(uri.scheme.equals("https", ignoreCase = true)) { "Only HTTPS addresses" }
        require(uri.port == -1 || uri.port == 443) { "Only the HTTPS port (443)" }
        val host = uri.host.lowercase()
        require(PluginManifest.hostAllowed(approved(), host)) { "$host is not one of the sites approved for $pluginId" }
        return uri
    }

    fun request(method: String, url: String, headers: Map<String, String>, body: String?): PluginHttpResponse {
        val m = method.uppercase()
        require(m in METHODS) { "Method $method: ${METHODS.joinToString()}" }
        val uri = check(url)
        throttle()
        val b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
        for ((k, v) in headers) {
            require(HEADER.matches(k) && k.lowercase() !in FORBIDDEN_HEADERS) { "Header $k is not allowed" }
            require(v.length <= 4096 && '\n' !in v && '\r' !in v) { "Header $k: invalid value" }
            b.header(k, v)
        }
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) b.header("User-Agent", "ThermoBox-Plugin/$pluginId")
        require((body?.length ?: 0) <= MAX_BODY) { "Request body too large" }
        b.method(m, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body))
        val response = client.send(b.build(), HttpResponse.BodyHandlers.ofInputStream())
        val text = response.body().use { input ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                require(out.size() + n <= MAX_BODY) { "The answer of ${uri.host} is larger than ${MAX_BODY / 1024 / 1024} MB" }
                out.write(chunk, 0, n)
            }
            out.toString(Charsets.UTF_8)
        }
        val h = response.headers().map().filterKeys { it.lowercase() !in HIDDEN_HEADERS }.mapValues { it.value.joinToString(", ") }
        return PluginHttpResponse(response.statusCode(), h, text)
    }

    @Synchronized
    private fun throttle() {
        val now = System.currentTimeMillis()
        while (recent.isNotEmpty() && recent.peekFirst() < now - 60_000) recent.pollFirst()
        require(recent.size < perMinute) { "$perMinute requests a minute at most" }
        recent.addLast(now)
    }

    companion object {
        const val MAX_BODY = 2 * 1024 * 1024
        private val METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE")
        private val HEADER = Regex("^[A-Za-z0-9-]{1,64}$")
        private val FORBIDDEN_HEADERS = setOf("host", "connection", "content-length", "expect", "upgrade", "transfer-encoding", "proxy-authorization")
        private val HIDDEN_HEADERS = setOf("set-cookie")
    }
}
