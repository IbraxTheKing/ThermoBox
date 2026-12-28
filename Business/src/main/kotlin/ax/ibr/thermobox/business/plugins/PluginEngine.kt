package ax.ibr.thermobox.business.plugins

import ax.ibr.thermobox.common.access.AccessScope
import ax.ibr.thermobox.persistence.plugins.PluginTables

/** A task a plugin asked for: [name] every [minutes]. */
data class PluginTask(val name: String, val minutes: Int)

/** A route a plugin answers: [method] [path] (`:name` for a part of the path). */
data class PluginRoute(val method: String, val path: String)

/** What a plugin answered to a client. */
data class PluginReply(val status: Int, val body: String)

/** The user a route answers, as the plugin sees them. */
data class PluginCaller(val id: Long?, val username: String?, val role: String?, val scope: AccessScope)

/** What the server gives a plugin to run, and nothing else: each is limited to that plugin. */
class PluginServices(
    val state: () -> PluginState,
    val tables: PluginTables?,
    val data: PluginData,
    val http: PluginHttp,
    val log: PluginLog,
)

/** One plugin running. */
interface PluginRuntime {
    val pkg: PluginPackage
    val log: PluginLog
    val tasks: List<PluginTask>
    val routes: List<PluginRoute>

    /** Why it stopped by itself, null while it runs. */
    val failure: String?

    val id: String get() = pkg.manifest.id

    /** Runs the plugin's code; it declares there its tasks and routes. */
    fun start()
    fun runTask(name: String): Boolean
    fun answer(method: String, path: String, query: Map<String, String>, body: String?, user: PluginCaller): PluginReply
    fun stop()
}

/**
 * What runs the code of the server plugins. The server does not contain one: PluginEngine.jar (the
 * PluginEngine module: GraalJS, about 40 MB) is a package of its own, installed when the
 * administrator wants plugins ([PluginEngineManager]) and found there by [java.util.ServiceLoader].
 *
 * [API] is to be increased when anything PluginEngine.jar uses of the server changes: an engine
 * made for another one is not loaded.
 */
interface PluginEngine : AutoCloseable {
    /** The API it was compiled with: a method, for the value not to be taken from the server's. */
    val api: Int

    /** « GraalJS 25.0.1 » */
    val description: String

    fun create(pkg: PluginPackage, services: PluginServices): PluginRuntime

    companion object {
        const val API = 1
    }
}
