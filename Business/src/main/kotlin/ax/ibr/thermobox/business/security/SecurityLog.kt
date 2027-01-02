package ax.ibr.thermobox.business.security

import java.util.concurrent.ConcurrentHashMap

/**
 * What an administrator must be able to find in the output of the server: refused logins,
 * registrations and origins, HTTPS, MQTT. One line each, `[ThermoBox security] <event>: …`.
 *
 * What comes from a request is cleaned first ([clean]): no line break nor control character, so
 * nobody writes a false line, and a limited length. Never a password, a token or a secret.
 * The same event about the same [key] is written once a minute at most: an attack does not fill the disk.
 */
object SecurityLog {

    private const val EVERY_MS = 60_000L
    private const val MAX_KEYS = 5_000
    private val last = ConcurrentHashMap<String, Long>()

    @Volatile internal var output: (String) -> Unit = { System.err.println(it) }

    fun warn(event: String, message: String, key: String = "") {
        if (!due("$event $key", System.currentTimeMillis())) return
        output("[ThermoBox security] $event: $message")
    }

    internal fun due(key: String, now: Long): Boolean {
        if (last.size >= MAX_KEYS) {
            last.entries.removeIf { now - it.value >= EVERY_MS }
            // Still full: many different keys in a minute. They share one line
            if (last.size >= MAX_KEYS && key != OTHERS && !last.containsKey(key)) return due(OTHERS, now)
        }
        var write = false
        last.compute(key) { _, before ->
            if (before == null || now - before >= EVERY_MS) { write = true; now } else before
        }
        return write
    }

    private const val OTHERS = "others"

    /** [text] on one line, [max] characters at most. */
    fun clean(text: String?, max: Int = 80): String {
        val t = text.orEmpty().map { c -> if (c.isISOControl() || c == '\u2028' || c == '\u2029') '?' else c }.joinToString("")
        return if (t.length > max) t.take(max) + "…" else t
    }

    internal fun reset() = last.clear()
}
