package ax.ibr.thermobox.restserver.filters

import ax.ibr.thermobox.common.config.ServerEnvironment
import java.net.URI

/**
 * Which web pages may call the API from a browser:
 * - `THERMOBOX_CORS_ALLOWED_ORIGINS`: `https://client.example.com,https://other.example.com`, or `*`
 *   for every one (default, as before 27.1.1)
 * - `THERMOBOX_CORS_ALLOW_APPS`: with a list, the ThermoBox applications too (their pages have an origin
 *   of their own, see [APPS]); `true` by default
 * - `THERMOBOX_CORS_ALLOWED_METHODS`, `THERMOBOX_CORS_ALLOWED_HEADERS`: what those pages may use
 * - `THERMOBOX_CORS_ALLOW_CREDENTIALS`: `false` by default, and the clients need nothing else: their
 *   token is a header, there is no cookie. Refused with `*`
 */
class CorsPolicy(
    /** null: every origin. */
    private val origins: Set<String>? = null,
    val methods: List<String> = METHODS,
    val headers: List<String> = HEADERS,
    val credentials: Boolean = false,
) {
    init {
        check(!credentials || origins != null) { "THERMOBOX_CORS_ALLOW_CREDENTIALS=true needs a list of origins in THERMOBOX_CORS_ALLOWED_ORIGINS, not *" }
    }

    val everyOrigin: Boolean get() = origins == null

    fun allows(origin: String): Boolean = origins == null || normalize(origin) in origins

    fun allowsMethod(method: String): Boolean = methods.any { it.equals(method, ignoreCase = true) }

    /** What `Access-Control-Allow-Origin` says to [origin]; null: nothing, the browser refuses the page. */
    fun answer(origin: String?): String? = when {
        origins == null -> "*"
        origin != null && allows(origin) -> origin
        else -> null
    }

    override fun toString() = if (origins == null) "*" else origins.joinToString(", ")

    companion object {
        val METHODS = listOf("GET", "POST", "PUT", "DELETE", "OPTIONS", "HEAD")
        val HEADERS = listOf("Content-Type", "Accept", "Authorization")

        /** Windows (Tauri), macOS and Linux (Tauri), Android and iOS (Capacitor). */
        val APPS = listOf("http://tauri.localhost", "https://tauri.localhost", "tauri://localhost", "https://localhost", "capacitor://localhost")

        private val TOKEN = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]+$")

        private fun normalize(origin: String) = origin.trim().lowercase().removeSuffix("/")

        /** @throws IllegalStateException for a value that cannot be used */
        fun fromEnvironment(env: Map<String, String> = ServerEnvironment.variables): CorsPolicy {
            fun list(name: String) = env[name]?.split(',', ' ')?.map { it.trim() }?.filter { it.isNotEmpty() }?.ifEmpty { null }
            fun flag(name: String, default: Boolean) = when (val s = env[name]?.trim()?.lowercase()?.ifEmpty { null }) {
                null -> default
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> error("$name=$s is not valid: true or false")
            }
            fun tokens(name: String, default: List<String>) = list(name)?.onEach { check(TOKEN.matches(it) && it != "*") { "$name: $it is not valid" } } ?: default

            val given = list("THERMOBOX_CORS_ALLOWED_ORIGINS")
            val origins = if (given == null || given == listOf("*")) null else {
                given.forEach { check(isOrigin(it)) { "THERMOBOX_CORS_ALLOWED_ORIGINS: $it is not an origin (https://client.example.com, without a path)" } }
                (given + if (flag("THERMOBOX_CORS_ALLOW_APPS", true)) APPS else emptyList()).map { normalize(it) }.toCollection(linkedSetOf())
            }
            return CorsPolicy(
                origins,
                tokens("THERMOBOX_CORS_ALLOWED_METHODS", METHODS).map { it.uppercase() },
                tokens("THERMOBOX_CORS_ALLOWED_HEADERS", HEADERS),
                flag("THERMOBOX_CORS_ALLOW_CREDENTIALS", false),
            )
        }

        private fun isOrigin(text: String): Boolean {
            val u = runCatching { URI(text.removeSuffix("/")) }.getOrNull() ?: return false
            return u.scheme != null && u.host != null && u.rawPath.isNullOrEmpty() && u.rawQuery == null && u.rawFragment == null && u.rawUserInfo == null
        }

        val instance: CorsPolicy by lazy { fromEnvironment() }
    }
}
