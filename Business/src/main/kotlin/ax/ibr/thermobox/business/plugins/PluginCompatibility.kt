package ax.ibr.thermobox.business.plugins

import ax.ibr.thermobox.common.update.Version

/**
 * The PluginEngine versions a plugin says it works with (« engine » of its plugin.json): from
 * [min], up to [max] when the author sets a limit. `27.6` as a limit covers every 27.6.x.
 */
data class EngineRange(val min: String, val max: String? = null) {

    /** « 27.1 or later », « 27.1 to 27.6 » */
    val text: String get() = if (max == null) "$min or later" else if (max == min) min else "$min to $max"

    companion object {
        /** A plugin approved before « engine » had to be declared: made for the first engine. */
        val FIRST = EngineRange("27.1")
    }
}

/**
 * What a PluginEngine.jar says of itself (thermobox-plugin-engine.properties, also published next
 * to it in a release):
 * - [version]: its version, not always the server's;
 * - [serverApi]: the [PluginEngine.API] it needs of the server, at least;
 * - [pluginsFrom]: the oldest plugins it still runs. Raising it is what breaks plugins.
 */
data class PluginEngineInfo(val version: String, val serverApi: Int = 1, val pluginsFrom: String? = null) {

    /** Why this engine does not run on this server, null when it does. */
    fun refusesServer(api: Int = PluginEngine.API): String? =
        if (serverApi > api) "PluginEngine $version needs a newer ThermoBox server" else null

    /** Why this engine does not run a plugin made for [range], null when it does. */
    fun refuses(range: EngineRange?): String? {
        // A development build is taken as the newest
        val mine = Version.parse(version)?.let { listOf(it.year, it.month, it.patch) } ?: return null
        val r = range ?: EngineRange.FIRST
        val max = r.max?.let { numbers(it) }
        if (compare(mine, numbers(r.min)) < 0) return "it needs PluginEngine ${r.min} or later"
        if (max != null && compare(mine, max) > 0) return "it is made for PluginEngine ${r.max} at most"
        // An author who names this engine as a limit tried it: their word is taken
        if (pluginsFrom != null && max == null && compare(numbers(r.min), numbers(pluginsFrom)) < 0) {
            return "PluginEngine $version only runs plugins made for $pluginsFrom or later"
        }
        return null
    }

    companion object {
        private fun numbers(v: String): List<Int> = v.split('.').map { it.toInt() }

        /** On the parts [b] gives: 27.6.3 is equal to 27.6. */
        private fun compare(a: List<Int>, b: List<Int>): Int {
            for (i in b.indices) {
                val c = a.getOrElse(i) { 0 }.compareTo(b[i])
                if (c != 0) return c
            }
            return 0
        }
    }
}

/** A plugin in use that an engine would not run, and why. */
data class EngineBlocker(val id: String, val name: String, val version: String, val reason: String)
