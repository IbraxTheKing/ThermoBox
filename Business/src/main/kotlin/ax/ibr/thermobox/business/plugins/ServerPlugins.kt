package ax.ibr.thermobox.business.plugins

import ax.ibr.thermobox.common.config.ServerEnvironment
import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.persistence.dataservices.AlertDataService
import ax.ibr.thermobox.persistence.plugins.PluginTables
import ax.ibr.thermobox.persistence.plugins.PluginTable
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** A plugin as the administrator sees it. */
data class ServerPluginInfo(
    val manifest: PluginManifest?,
    val state: PluginState?,
    /** An archive sent and waiting for approval, with what it asks. */
    val pending: PendingPlugin?,
    val running: Boolean,
    val error: String?,
    val tasks: List<PluginTask>,
    val routes: List<PluginRoute>,
) {
    val id: String get() = manifest?.id ?: pending!!.manifest.id
}

/** An archive waiting for the administrator: what it asks, and what changes from the version installed. */
data class PendingPlugin(
    val manifest: PluginManifest,
    val sha256: String,
    /** Permissions asked that the installed version does not have. */
    val newPermissions: Set<String>,
    /** Sites asked that the installed version cannot reach. */
    val newNetwork: List<String>,
    val warnings: List<String>,
)

/** The client part of a running plugin, for the clients that accept the server plugins. */
data class PluginClientPart(val id: String, val name: String, val version: String, val sha256: String, val size: Int)

/**
 * The server plugins: their installation (always approved by an administrator, who sees every
 * permission and site asked), their start, their tasks and their routes.
 *
 * Nothing runs that was not approved: the archive must be the one approved (SHA-256) and the
 * permissions and sites the plugin may use are those approved, not those of its plugin.json.
 *
 * They need an engine ([PluginEngineManager], a package of its own): without it nothing here runs
 * and nothing can be installed; what was installed before is kept, and starts again with it.
 *
 * `THERMOBOX_PLUGINS=false`: no plugin runs on this server (they stay installed).
 */
class ServerPlugins(
    directory: Path,
    private val locks: () -> AlertDataService,
    private val tablesOf: (String, List<PluginTable>) -> PluginTables,
    private val data: PluginData,
    private val engine: () -> PluginEngine?,
    private val enabled: Boolean = ServerEnvironment.variables["THERMOBOX_PLUGINS"]?.trim()?.lowercase() != "false",
    /** What the engine installed says of itself, null when none is. */
    private val engineInfo: () -> PluginEngineInfo? = { null },
) {
    private val store = PluginStore(directory)
    private val running = ConcurrentHashMap<String, PluginRuntime>()
    private val errors = ConcurrentHashMap<String, String>()
    private val schedules = ConcurrentHashMap<String, List<ScheduledFuture<*>>>()
    // Only a server with plugins has these threads
    private val schedulerHolder = lazy {
        Executors.newScheduledThreadPool(2) { r -> Thread(r, "plugin-tasks").apply { isDaemon = true } }
    }
    private val scheduler: ScheduledExecutorService get() = schedulerHolder.value

    /** THERMOBOX_PLUGINS is not false: the administrator of the machine lets plugins be used. */
    val allowed: Boolean get() = enabled

    /** Plugins can run: allowed, and the engine is there. */
    val active: Boolean get() = enabled && engine() != null

    /** Starts the plugins enabled (the engine was loaded). */
    @Synchronized
    fun start() {
        if (!active) return
        for (s in store.states().values) if (s.enabled) launch(s.id)
        if (running.isNotEmpty()) println("Server plugins: ${running.keys.sorted().joinToString()}")
    }

    fun stop() {
        haltAll()
        if (schedulerHolder.isInitialized()) scheduler.shutdownNow()
    }

    /** Stops every plugin, which stay installed and enabled (the engine is removed or replaced). */
    @Synchronized
    fun haltAll() {
        for (id in running.keys.toList()) halt(id)
    }

    /** The plugins that run now. */
    fun runningIds(): Set<String> = running.values.filter { it.failure == null }.map { it.id }.toSet()

    /**
     * The plugins in use that [engine] would not run: enabled, and accepted by the engine installed
     * (one that is already incompatible does not hold back the version it waits for).
     */
    @Synchronized
    fun blockers(engine: PluginEngineInfo): List<EngineBlocker> {
        val now = engineInfo() ?: return emptyList()
        return store.states().values.filter { it.enabled }.mapNotNull { s ->
            val m = runCatching { store.readPackage(s.id) }.getOrNull()?.manifest ?: return@mapNotNull null
            if (now.refuses(m.engine) != null) return@mapNotNull null
            engine.refuses(m.engine)?.let { EngineBlocker(m.id, m.name, m.version, it) }
        }.sortedBy { it.name.lowercase() }
    }

    private fun needEngine() = check(engine() != null) { "PluginEngine is not installed on this server" }

    @Synchronized
    fun list(): List<ServerPluginInfo> {
        val states = store.states()
        val ids = (states.keys + store.pendingIds()).toSortedSet()
        return ids.mapNotNull { info(it, states[it]) }
    }

    fun info(id: String): ServerPluginInfo? = info(id, store.state(id))

    private fun info(id: String, state: PluginState?): ServerPluginInfo? {
        val pkg = running[id]?.pkg ?: runCatching { store.readPackage(id) }.getOrNull()
        val pending = runCatching { store.readPending(id) }.getOrNull()
        if (pkg == null && pending == null) return null
        val r = running[id]
        return ServerPluginInfo(
            manifest = pkg?.manifest,
            state = state,
            pending = pending?.let { pendingOf(it, state) },
            running = r != null && r.failure == null,
            error = r?.failure ?: errors[id],
            tasks = r?.tasks?.toList() ?: emptyList(),
            routes = r?.routes?.toList() ?: emptyList(),
        )
    }

    private fun pendingOf(pkg: PluginPackage, state: PluginState?): PendingPlugin {
        val m = pkg.manifest
        val warnings = mutableListOf<String>()
        m.minServer?.let { min -> if (!serverAtLeast(min)) warnings += "This plugin asks for ThermoBox $min or later (this server: ${BuildInfo.text})" }
        engineInfo()?.refuses(m.engine)?.let { warnings += "Not compatible with the PluginEngine of this server (${engineInfo()?.version}): $it" }
        val removedTables = store.readPackage(m.id)?.manifest?.tables?.map { it.name }?.minus(m.tables.map { it.name }.toSet()).orEmpty()
        if (removedTables.isNotEmpty()) warnings += "Tables no longer declared (their data is kept): ${removedTables.joinToString()}"
        return PendingPlugin(
            manifest = m,
            sha256 = pkg.sha256,
            newPermissions = m.permissions.map { it.key }.toSet() - (state?.permissions ?: emptySet()),
            newNetwork = m.network - (state?.network ?: emptyList()).toSet(),
            warnings = warnings,
        )
    }

    /** Checks an archive sent by an administrator and keeps it until it is approved. */
    @Synchronized
    fun upload(bytes: ByteArray): ServerPluginInfo {
        needEngine()
        val pkg = PluginPackage.read(bytes)
        require(pkg.manifest.engine != null) {
            "plugin.json: \"engine\" is required, the PluginEngine versions the plugin works with: \"engine\": \"27.1\""
        }
        store.savePending(pkg)
        return info(pkg.manifest.id)!!
    }

    /**
     * The administrator [by] approves the archive pending for [id], with every permission and site
     * it asks: it replaces the version installed (its settings kept), started if [enable].
     */
    @Synchronized
    fun approve(id: String, sha256: String, enable: Boolean, by: String?): ServerPluginInfo {
        needEngine()
        val pkg = store.readPending(id) ?: throw NoSuchElementException("No archive of $id waits for approval")
        // What the administrator saw is what is installed: another archive sent meanwhile is not
        require(pkg.sha256 == sha256) { "The archive waiting is not the one shown (sent again meanwhile?): reload the page" }
        pkg.manifest.minServer?.let { require(serverAtLeast(it)) { "This plugin needs ThermoBox $it or later" } }
        engineInfo()?.refuses(pkg.manifest.engine)?.let {
            throw IllegalArgumentException("Not compatible with the PluginEngine of this server (${engineInfo()?.version}): $it")
        }
        val before = store.state(id)
        val settings = before?.settings?.filterKeys { k -> pkg.manifest.settings.any { it.key == k } } ?: emptyMap()
        halt(id)
        store.promote(id)
        store.save(
            PluginState(
                id = id,
                enabled = enable,
                permissions = pkg.manifest.permissions.map { it.key }.toSet(),
                network = pkg.manifest.network,
                settings = settings,
                sha256 = pkg.sha256,
                approvedAt = PluginStore.now(),
                approvedBy = by,
            ),
        )
        errors.remove(id)
        if (enable) launch(id)
        return info(id)!!
    }

    @Synchronized
    fun reject(id: String) {
        store.dropPending(id)
    }

    @Synchronized
    fun setEnabled(id: String, enable: Boolean): ServerPluginInfo {
        val s = store.state(id) ?: throw NoSuchElementException("No plugin $id installed")
        store.save(s.copy(enabled = enable))
        halt(id)
        errors.remove(id)
        if (enable) launch(id)
        return info(id)!!
    }

    /**
     * Changes the settings given in [values] (null or empty: back to the default), the others kept;
     * the plugin starts again with them.
     */
    @Synchronized
    fun setSettings(id: String, values: Map<String, Any?>): ServerPluginInfo {
        val s = store.state(id) ?: throw NoSuchElementException("No plugin $id installed")
        val pkg = store.readPackage(id) ?: throw NoSuchElementException("No plugin $id installed")
        val cleared = values.filterValues { it == null || (it is String && it.isBlank()) }.keys
        val merged = s.settings.filterKeys { k -> k !in cleared && pkg.manifest.settings.any { it.key == k } } + PluginSettings.clean(pkg.manifest, values)
        store.save(s.copy(settings = merged))
        if (s.enabled) {
            halt(id)
            launch(id)
        }
        return info(id)!!
    }

    /** Removes the plugin; with [data], its tables too (nothing else of the database is touched). */
    @Synchronized
    fun remove(id: String, data: Boolean) {
        val pkg = runCatching { store.readPackage(id) }.getOrNull()
        halt(id)
        if (data && pkg != null) tablesOf(id, pkg.manifest.tables).dropAll()
        store.forget(id)
        store.removeFiles(id)
        errors.remove(id)
    }

    fun logs(id: String): List<PluginLogLine> = running[id]?.log?.lines() ?: logBooks[id]?.lines() ?: emptyList()

    /** The log of the plugins stopped, kept to say why. */
    private val logBooks = ConcurrentHashMap<String, PluginLog>()

    /** Answers a client: the route [method] [path] of the plugin [id]. Null: no such plugin running. */
    fun answer(id: String, method: String, path: String, query: Map<String, String>, body: String?, caller: PluginCaller): PluginReply? {
        val r = running[id] ?: return null
        if (r.failure != null || PluginPermission.ROUTES.key !in (store.state(id)?.permissions ?: emptySet())) return null
        return r.answer(method, path, query, body, caller).also { recover(r) }
    }

    /** A plugin whose context was cancelled (too much work in one call) starts again. */
    private fun recover(r: PluginRuntime) {
        val why = r.failure ?: return
        synchronized(this) {
            if (running[r.id] !== r) return
            r.log.add("warn", "Started again: $why")
            halt(r.id)
            launch(r.id)
        }
    }

    /** The client parts of the plugins running. */
    fun clientParts(): List<PluginClientPart> = running.values.filter { it.failure == null }
        .filter { PluginPermission.CLIENT.key in (store.state(it.id)?.permissions ?: emptySet()) }
        .mapNotNull { r ->
            val archive = r.pkg.clientArchive ?: return@mapNotNull null
            PluginClientPart(r.id, r.pkg.manifest.name, r.pkg.manifest.version, r.pkg.clientSha256!!, archive.size)
        }.sortedBy { it.id }

    fun clientArchive(id: String): ByteArray? {
        val r = running[id]?.takeIf { it.failure == null } ?: return null
        if (PluginPermission.CLIENT.key !in (store.state(id)?.permissions ?: emptySet())) return null
        return r.pkg.clientArchive
    }

    private fun launch(id: String) {
        val engine = engine()
        if (!enabled || engine == null || running.containsKey(id)) return
        val state = store.state(id) ?: return
        val log = PluginLog(id)
        logBooks[id] = log
        try {
            val pkg = store.readPackage(id) ?: throw IllegalStateException("Its archive is missing")
            check(pkg.sha256 == state.sha256) { "Its archive is not the one approved (changed on the disk): approve it again" }
            check(pkg.manifest.permissions.map { it.key }.toSet() == state.permissions) { "Its permissions are not those approved: approve it again" }
            engineInfo()?.let { e -> e.refuses(pkg.manifest.engine)?.let { throw IllegalStateException("Not compatible with PluginEngine ${e.version}: $it") } }
            val tables = if (PluginPermission.STORAGE.key in state.permissions && pkg.manifest.tables.isNotEmpty()) {
                tablesOf(id, pkg.manifest.tables).also { it.ensure() }
            } else null
            val http = PluginHttp(id, { store.state(id)?.network ?: emptyList() })
            val current = { store.state(id) ?: state.copy(permissions = emptySet(), network = emptyList()) }
            val runtime = engine.create(pkg, PluginServices(current, tables, data, http, log))
            try {
                runtime.start()
            } catch (e: Exception) {
                runtime.stop()
                throw e
            }
            running[id] = runtime
            errors.remove(id)
            schedules[id] = runtime.tasks.map { t ->
                val lock = "tb-plugin-" + PluginPackage.sha256(id.toByteArray()).take(16) + "-" + t.name.take(20)
                scheduler.scheduleWithFixedDelay({
                    try {
                        // One server at a time runs a task, when several share the database
                        locks().exclusively(lock) { runtime.runTask(t.name) }
                        recover(runtime)
                    } catch (e: Exception) {
                        log.add("error", "Task ${t.name}: ${e.message}")
                    }
                }, FIRST_RUN_SECONDS, t.minutes * 60L, TimeUnit.SECONDS)
            }
            log.add("info", "Started (${pkg.manifest.version}): ${runtime.tasks.size} task(s), ${runtime.routes.size} route(s)")
        } catch (e: Exception) {
            val m = (e.message ?: e.javaClass.simpleName).take(500)
            errors[id] = m
            log.add("error", "Not started: $m")
        }
    }

    private fun halt(id: String) {
        schedules.remove(id)?.forEach { it.cancel(false) }
        running.remove(id)?.stop()
    }

    companion object {
        private const val FIRST_RUN_SECONDS = 10L

        /** Goes through what an engine uses of the server: one of another version must find it all. */
        private val SELF_TEST = """
            thermobox.log.info('self test', thermobox.plugin.id);
            thermobox.tasks.every(60, 'tick', () => thermobox.log.info('tick'));
            thermobox.routes.get('/sum', (r) => ({
              sum: [1, 2, thermobox.settings.get('n')].reduce((a, b) => a + b, 0),
              java: typeof Java,
              room: thermobox.rooms.list()[0].name,
              none: thermobox.climate.current(1),
            }));
        """.trimIndent()

        /**
         * Starts a small plugin in memory and calls it: whether [engine] works with this Java and
         * this server. Touches nothing else. Done before an engine is installed, and by
         * `java -jar RestServer.jar --check-plugins`.
         */
        fun selfTest(engine: PluginEngine): String {
            val out = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(out).use { z ->
                z.putNextEntry(java.util.zip.ZipEntry("plugin.json"))
                z.write("""{"id":"ax.ibr.self-test","name":"Self test","version":"1.0.0","engine":"27.1","permissions":["rooms.read","climate.read","routes","tasks"],"settings":[{"key":"n","type":"integer","default":3}]}""".toByteArray())
                z.putNextEntry(java.util.zip.ZipEntry("server.js"))
                z.write(SELF_TEST.toByteArray())
                z.closeEntry()
            }
            val pkg = PluginPackage.read(out.toByteArray())
            val state = PluginState(pkg.manifest.id, true, pkg.manifest.permissions.map { it.key }.toSet(), emptyList(), emptyMap(), pkg.sha256, PluginStore.now(), null)
            val none = object : PluginData {
                override fun rooms(scope: ax.ibr.thermobox.common.access.AccessScope?): List<Map<String, Any?>> =
                    listOf(mapOf("id" to 1L, "name" to "Room", "kind" to "room", "parent" to null, "children" to emptyList<Long>()))
                override fun current(id: Long, scope: ax.ibr.thermobox.common.access.AccessScope?): Map<String, Any?>? = null
                override fun history(id: Long, from: java.time.Instant, to: java.time.Instant, scope: ax.ibr.thermobox.common.access.AccessScope?): List<Map<String, Any?>>? = null
            }
            val runtime = engine.create(pkg, PluginServices({ state }, null, none, PluginHttp(pkg.manifest.id, { emptyList() }), PluginLog(pkg.manifest.id)))
            try {
                runtime.start()
                val reply = runtime.answer("GET", "/sum", emptyMap(), null, PluginCaller(null, "self-test", null, ax.ibr.thermobox.common.access.AccessScope.ALL))
                check(reply.status == 200 && reply.body == """{"sum":6,"java":"undefined","room":"Room","none":null}""" && runtime.runTask("tick") && runtime.tasks.size == 1) { "Unexpected answer ${reply.status}: ${reply.body}" }
                return "${engine.description}, Java ${Runtime.version()}"
            } finally {
                runtime.stop()
            }
        }

        /** Whether this server is [min] (27.1, 27.1.2) or later; a development build always is. */
        fun serverAtLeast(min: String): Boolean {
            val v = BuildInfo.version ?: return true
            val p = min.split('.').map { it.toInt() }
            val mine = listOf(v.year, v.month, v.patch)
            for (i in 0 until 3) {
                val want = p.getOrElse(i) { 0 }
                if (mine[i] != want) return mine[i] > want
            }
            return true
        }
    }
}
