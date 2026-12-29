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
 * The two are of any version: an engine newer than the server is installed on it (the engine 27.2 on
 * a server 27.1), and an engine older than the server goes on running. So what an engine uses of the
 * server (this file, [PluginPackage], [PluginManifest], [PluginData], [PluginHttp], [PluginLog],
 * PluginTables) **only grows**: nothing there is removed, renamed or given another type.
 *
 * [API] is increased when something is added that an engine may need. An engine asks for the
 * smallest one it works with ([api]); one that asks for more than the server has is refused.
 * CI runs this engine on the servers, and the engines on this server, of `PluginEngine/compat.txt`.
 */
interface PluginEngine : AutoCloseable {
    /** The smallest [API] of the server it works with (written in the engine, never the server's value). */
    val api: Int

    /** « GraalJS 25.0.1 » */
    val description: String

    fun create(pkg: PluginPackage, services: PluginServices): PluginRuntime

    companion object {
        const val API = 1
    }
}
