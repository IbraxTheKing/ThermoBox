package ax.ibr.thermobox.business.plugins

import java.time.Instant
import java.util.ArrayDeque

data class PluginLogLine(val at: String, val level: String, val text: String)

/** The last lines a plugin wrote (and the errors the server met running it), for the administrator. */
class PluginLog(private val pluginId: String, private val max: Int = 300) {
    private val lines = ArrayDeque<PluginLogLine>()

    @Synchronized
    fun add(level: String, text: String) {
        val l = if (level in LEVELS) level else "info"
        val t = text.take(2000)
        lines.addLast(PluginLogLine(Instant.now().toString(), l, t))
        while (lines.size > max) lines.pollFirst()
        val out = if (l == "error" || l == "warn") System.err else System.out
        out.println("[plugin $pluginId] $l: ${t.take(500)}")
    }

    @Synchronized
    fun lines(): List<PluginLogLine> = lines.toList()

    companion object {
        val LEVELS = setOf("debug", "info", "warn", "error")
    }
}
