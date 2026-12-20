package ax.ibr.thermobox.business.plugins

import ax.ibr.thermobox.common.access.AccessScope
import ax.ibr.thermobox.persistence.plugins.PluginCondition
import ax.ibr.thermobox.persistence.plugins.PluginTables
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.graalvm.polyglot.Context
import org.graalvm.polyglot.EnvironmentAccess
import org.graalvm.polyglot.HostAccess
import org.graalvm.polyglot.PolyglotAccess
import org.graalvm.polyglot.PolyglotException
import org.graalvm.polyglot.ResourceLimits
import org.graalvm.polyglot.Source
import org.graalvm.polyglot.Value
import org.graalvm.polyglot.io.IOAccess
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** A task a plugin asked for: [name] every [minutes]. */
data class PluginTask(val name: String, val minutes: Int)

/** A route a plugin answers: [method] [path] (`:name` for a part of the path). */
data class PluginRoute(val method: String, val path: String)

/** What a plugin answered to a client. */
data class PluginReply(val status: Int, val body: String)

/** The user a route answers, as the plugin sees them. */
data class PluginCaller(val id: Long?, val username: String?, val role: String?, val scope: AccessScope)

/**
 * One server plugin running: its JavaScript in a GraalJS context of its own, on a thread of its
 * own (a JavaScript context is used by one thread at a time).
 *
 * The context reaches nothing of the server: no Java class ([HostAccess.EXPLICIT] and no class
 * lookup), no file ([IOAccess.NONE]), no process, no thread, no environment variable, no other
 * language. It only has the `thermobox` object, which calls [Bridge.call] with JSON, and the
 * server checks there each call against the permissions approved. Its CPU is bounded (a number of
 * statements per call, and a time limit after which it is interrupted).
 */
class PluginRuntime(
    val pkg: PluginPackage,
    private val state: () -> PluginState,
    private val tables: PluginTables?,
    private val data: PluginData,
    private val http: PluginHttp,
    val log: PluginLog,
) {
    val id: String get() = pkg.manifest.id
    private val manifest get() = pkg.manifest
    private val mapper = ObjectMapper()

    private val thread: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "plugin-$id").apply { isDaemon = true }
    }
    private var context: Context? = null
    private var dispatch: Value? = null

    /** Filled while the plugin's code starts. */
    val tasks = mutableListOf<PluginTask>()
    val routes = mutableListOf<PluginRoute>()

    /** The user of the route being answered (on the plugin's thread only); null in a task. */
    private var caller: PluginCaller? = null

    /** While the plugin's code starts: the only moment it may declare tasks. */
    private var starting = false

    @Volatile
    var failure: String? = null
        private set

    /** Runs the plugin's code; it declares there its tasks and routes. */
    fun start() {
        run(START_TIMEOUT) {
            val ctx = Context.newBuilder("js")
                .allowHostAccess(HostAccess.EXPLICIT)
                .allowHostClassLookup { false }
                .allowHostClassLoading(false)
                .allowIO(IOAccess.NONE)
                .allowCreateThread(false)
                .allowCreateProcess(false)
                .allowNativeAccess(false)
                .allowEnvironmentAccess(EnvironmentAccess.NONE)
                .allowPolyglotAccess(PolyglotAccess.NONE)
                .option("engine.WarnInterpreterOnly", "false")
                .resourceLimits(ResourceLimits.newBuilder().statementLimit(STATEMENTS, null).build())
                .build()
            context = ctx
            val prelude = ctx.eval(Source.newBuilder("js", PRELUDE, "thermobox-prelude.js").buildLiteral())
            val info = mapper.writeValueAsString(mapOf("id" to manifest.id, "name" to manifest.name, "version" to manifest.version))
            dispatch = prelude.execute(Bridge(), info)
            starting = true
            try {
                ctx.eval(Source.newBuilder("js", pkg.main, manifest.main).buildLiteral())
            } finally {
                starting = false
            }
            Unit
        }
    }

    /** Runs the task [name] the plugin declared. */
    fun runTask(name: String): Boolean = try {
        run(TASK_TIMEOUT) { invoke("task", name, "null") }
        true
    } catch (e: Exception) {
        log.add("error", "Task $name: ${message(e)}")
        false
    }

    /** Answers the request of [user] to [method] [path]. */
    fun answer(method: String, path: String, query: Map<String, String>, body: String?, user: PluginCaller): PluginReply = try {
        val request = mapper.createObjectNode()
        request.put("method", method)
        request.put("path", path)
        request.set<JsonNode>("query", mapper.valueToTree(query))
        request.set<JsonNode>("body", body?.takeIf { it.isNotBlank() }?.let { runCatching { mapper.readTree(it) }.getOrNull() })
        request.set<JsonNode>("user", mapper.valueToTree(mapOf("id" to user.id, "username" to user.username, "role" to user.role)))
        val text = run(ROUTE_TIMEOUT) {
            caller = user
            try {
                invoke("route", "$method $path", mapper.writeValueAsString(request))
            } finally {
                caller = null
            }
        } ?: "null"
        val r = mapper.readTree(text)
        PluginReply(r.path("status").asInt(200).coerceIn(200, 599), mapper.writeValueAsString(r.get("body")))
    } catch (e: Exception) {
        log.add("error", "$method $path: ${message(e)}")
        PluginReply(500, mapper.writeValueAsString(mapOf("error" to "The plugin $id failed: ${message(e)}")))
    }

    /** Lets the plugin end what it does (thermobox.onStop), then closes its context. */
    fun stop() {
        try {
            if (context != null && failure == null) run(STOP_TIMEOUT) { invoke("stop", "", "null") }
        } catch (e: Exception) {
            log.add("warn", "Stop: ${message(e)}")
        }
        try {
            thread.submit(Runnable { context?.close(true) }).get(5, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }
        thread.shutdownNow()
    }

    private fun invoke(kind: String, name: String, payload: String): String? {
        val d = dispatch ?: throw IllegalStateException("The plugin is not started")
        val r = d.execute(kind, name, payload)
        return if (r.isString) r.asString() else null
    }

    /** Runs [block] on the plugin's thread, interrupted after [timeout]. */
    private fun <T> run(timeout: Duration, block: () -> T): T {
        failure?.let { throw IllegalStateException("The plugin is stopped after an error: $it") }
        val future = thread.submit(Callable {
            context?.resetLimits()
            block()
        })
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            // Stops the JavaScript where it is; a context that does not stop is closed.
            try {
                context?.interrupt(Duration.ofSeconds(2))
            } catch (_: Exception) {
                failure = "it did not stop after ${timeout.seconds} s"
                try { context?.close(true) } catch (_: Exception) {}
            }
            future.cancel(true)
            throw IllegalStateException("Longer than ${timeout.seconds} s: interrupted")
        } catch (e: java.util.concurrent.ExecutionException) {
            val cause = e.cause ?: e
            if (cause is PolyglotException && cause.isResourceExhausted) {
                // GraalJS cancels a context past its limit: the plugin is started again (ServerPlugins)
                failure = "too much work in one call (more than $STATEMENTS statements)"
                throw IllegalStateException("Too much work in one call (more than $STATEMENTS statements): interrupted")
            }
            if (cause is PolyglotException && (cause.isCancelled || cause.isExit)) {
                failure = cause.message ?: "stopped"
            }
            throw cause
        }
    }

    private fun message(e: Throwable): String = (e.message ?: e.javaClass.simpleName).take(500)

    /** What the plugin's JavaScript may ask of the server: one method, JSON in, JSON out. */
    inner class Bridge {
        @HostAccess.Export
        fun call(op: String, args: String): String = try {
            val a = mapper.readTree(args) ?: mapper.nullNode()
            mapper.writeValueAsString(mapOf("ok" to handle(op, a)))
        } catch (e: Exception) {
            mapper.writeValueAsString(mapOf("error" to message(e)))
        }
    }

    private fun need(p: PluginPermission) {
        require(p.key in state().permissions && manifest.has(p)) { "Permission \"${p.key}\" not granted to $id" }
    }

    private fun handle(op: String, a: JsonNode): Any? = when (op) {
        "log" -> log.add(a.path("level").asText("info"), a.path("text").asText("")).let { null }

        "settings.all" -> settings()
        "settings.get" -> settings()[a.path("key").asText()]

        "tasks.every" -> {
            need(PluginPermission.TASKS)
            val name = a.path("name").asText()
            val minutes = a.path("minutes").asInt(0)
            require(Regex("^[A-Za-z0-9_.-]{1,40}$").matches(name)) { "Invalid task name" }
            require(minutes in 1..10_080) { "A task runs every 1 minute to 7 days" }
            require(tasks.size < 20 && tasks.none { it.name == name }) { "Task $name already declared (20 at most)" }
            require(starting) { "Tasks are declared when the plugin starts, not later" }
            tasks += PluginTask(name, minutes)
            null
        }

        "routes.add" -> {
            need(PluginPermission.ROUTES)
            val method = a.path("method").asText().uppercase()
            val path = a.path("path").asText()
            require(method in setOf("GET", "POST", "PUT", "DELETE")) { "Route method: GET, POST, PUT or DELETE" }
            require(Regex("^(/[A-Za-z0-9_.:-]{1,60}){0,8}/?$").matches(path)) { "Invalid route path $path" }
            require(routes.size < 50) { "50 routes at most" }
            routes += PluginRoute(method, path)
            null
        }

        "rooms.list" -> {
            need(PluginPermission.ROOMS_READ)
            data.rooms(caller?.scope)
        }

        "climate.current" -> {
            need(PluginPermission.CLIMATE_READ)
            data.current(a.path("id").asLong(), caller?.scope)
        }

        "climate.history" -> {
            need(PluginPermission.CLIMATE_READ)
            val from = Instant.parse(a.path("from").asText())
            val to = Instant.parse(a.path("to").asText())
            require(!to.isBefore(from) && Duration.between(from, to) <= Duration.ofDays(400)) { "A period of 400 days at most" }
            data.history(a.path("id").asLong(), from, to, caller?.scope)
        }

        "http.request" -> {
            need(PluginPermission.NETWORK)
            val headers = a.path("headers").properties().associate { (k, v) -> k to v.asText() }
            val r = http.request(a.path("method").asText("GET"), a.path("url").asText(), headers, a.get("body")?.takeUnless { it.isNull }?.asText())
            mapOf("status" to r.status, "headers" to r.headers, "body" to r.body)
        }

        "tables.insert", "tables.update", "tables.delete", "tables.find", "tables.count" -> {
            need(PluginPermission.STORAGE)
            val t = tables ?: throw IllegalArgumentException("The plugin declares no table")
            val table = a.path("table").asText()
            val where = conditions(a.get("where"))
            when (op) {
                "tables.insert" -> t.insert(table, values(a.get("row")))
                "tables.update" -> t.update(table, where, values(a.get("values")))
                "tables.delete" -> t.delete(table, where)
                "tables.count" -> t.count(table, where)
                else -> t.find(
                    table, where,
                    orderBy = a.get("orderBy")?.let { o -> if (o.isArray) o.map { it.asText() } else listOf(o.asText()) } ?: listOf("id"),
                    limit = a.path("limit").asInt(100),
                    offset = a.path("offset").asInt(0),
                )
            }
        }

        else -> throw IllegalArgumentException("Unknown call $op")
    }

    private fun settings(): Map<String, Any?> {
        val values = state().settings
        return manifest.settings.associate { s -> s.key to (values[s.key] ?: s.default) }
    }

    private fun values(node: JsonNode?): Map<String, Any?> {
        require(node != null && node.isObject) { "An object of values is expected" }
        return node.properties().associate { (k, v) -> k to scalar(v) }
    }

    /** `[{column, op, value}]`, as the prelude builds it from `{ room: 5, at: { gte: … } }`. */
    private fun conditions(node: JsonNode?): List<PluginCondition> {
        if (node == null || node.isNull) return emptyList()
        require(node.isArray) { "Invalid conditions" }
        return node.map { c ->
            val v = c.get("value")
            PluginCondition(c.path("column").asText(), c.path("op").asText("eq"), if (v != null && v.isArray) v.map { scalar(it) } else scalar(v))
        }
    }

    private fun scalar(v: JsonNode?): Any? = when {
        v == null || v.isNull -> null
        v.isBoolean -> v.asBoolean()
        v.isIntegralNumber -> v.asLong()
        v.isNumber -> v.asDouble()
        v.isTextual -> v.asText()
        else -> throw IllegalArgumentException("A value must be a string, a number, a boolean or null")
    }

    companion object {
        private const val STATEMENTS = 20_000_000L
        private val START_TIMEOUT: Duration = Duration.ofSeconds(15)
        private val TASK_TIMEOUT: Duration = Duration.ofSeconds(120)
        private val ROUTE_TIMEOUT: Duration = Duration.ofSeconds(20)
        private val STOP_TIMEOUT: Duration = Duration.ofSeconds(5)

        /** The `thermobox` object of the plugins, on top of [Bridge.call]. */
        private val PRELUDE: String by lazy {
            PluginRuntime::class.java.getResourceAsStream("/thermobox-plugin-prelude.js")!!.use { String(it.readAllBytes(), Charsets.UTF_8) }
        }
    }
}
