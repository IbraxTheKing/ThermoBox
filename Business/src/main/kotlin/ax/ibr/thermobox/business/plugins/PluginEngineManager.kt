package ax.ibr.thermobox.business.plugins

import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.business.update.Downloader
import ax.ibr.thermobox.business.update.GitHubRelease
import ax.ibr.thermobox.business.update.GitHubReleases
import ax.ibr.thermobox.business.update.UpdateConfig
import ax.ibr.thermobox.common.update.Channel
import ax.ibr.thermobox.common.update.Version
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException
import java.io.InputStream
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import java.util.Properties
import java.util.ServiceLoader
import java.util.concurrent.ConcurrentHashMap
import java.util.jar.JarFile

/** PluginEngine.jar loaded: the engine, and the class loader that holds all of its classes. */
class LoadedEngine(val engine: PluginEngine, private val loader: URLClassLoader) : AutoCloseable {
    override fun close() {
        runCatching { engine.close() }
        runCatching { loader.close() }
    }
}

/** Reads and loads a PluginEngine.jar. */
object PluginEngineFile {

    private const val PROPERTIES = "thermobox-plugin-engine.properties"

    /** What the build wrote in the jar; null for a file that is not a plugin engine. */
    fun info(jar: Path): PluginEngineInfo? = runCatching {
        JarFile(jar.toFile()).use { j ->
            val entry = j.getEntry(PROPERTIES) ?: return null
            j.getInputStream(entry).use { info(it) }
        }
    }.getOrNull()

    /** From the properties alone, as a release publishes them ([PluginEngineManager.INFO_FILE]). */
    fun info(properties: InputStream): PluginEngineInfo? {
        val p = Properties().apply { load(properties) }
        fun text(name: String) = p.getProperty(name)?.trim()?.ifEmpty { null }
        val version = text("version") ?: return null
        // The first engines (27.1.0-beta.1) only wrote their version
        return PluginEngineInfo(version, text("server-api")?.toIntOrNull() ?: 1, text("plugins-from")?.takeIf { FROM.matches(it) })
    }

    private val FROM = Regex("\\d{2}\\.\\d{1,2}(\\.\\d{1,4})?")

    /** @throws IOException when it is not an engine for this server, or does not work on this Java */
    fun load(jar: Path): LoadedEngine {
        // The server's classes come from the server (parent first); GraalJS only from the jar
        val loader = URLClassLoader("plugin-engine", arrayOf(jar.toUri().toURL()), PluginEngine::class.java.classLoader)
        val thread = Thread.currentThread()
        val before = thread.contextClassLoader
        try {
            thread.contextClassLoader = loader
            val engine = ServiceLoader.load(PluginEngine::class.java, loader).firstOrNull()
                ?: throw IOException("${jar.fileName} is not a ThermoBox plugin engine")
            if (engine.api > PluginEngine.API) {
                throw IOException("This PluginEngine needs a newer ThermoBox server (API ${engine.api}, this server: ${PluginEngine.API})")
            }
            return LoadedEngine(engine, loader)
        } catch (e: Throwable) {
            runCatching { loader.close() }
            throw if (e is IOException) e else IOException("${jar.fileName} cannot be loaded: ${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            thread.contextClassLoader = before
        }
    }
}

/** What the administrator sees of the plugin engine (GET /api/v2/plugin-engine). */
data class PluginEngineStatus(
    /** False: THERMOBOX_PLUGINS=false on the machine, nothing to do from a client. */
    val allowed: Boolean,
    val installed: Boolean,
    val version: String?,
    /** Loaded: plugins can run. */
    val running: Boolean,
    val installing: Boolean,
    /** Bytes downloaded, and to download (0: not known yet). */
    val downloaded: Long,
    val total: Long,
    val error: String?,
    /** Size of the file installed, in bytes. */
    val size: Long?,
    val installedAt: String?,
    val installedBy: String?,
    /** A PluginEngine.jar waits in the folder [folder] of the server (a server without Internet). */
    val fileReady: Boolean,
    val folder: String,
    val serverVersion: String,
)

/** A version of the engine an administrator may install (GET /api/v2/plugin-engine/versions). */
data class PluginEngineVersion(
    val version: String,
    val prerelease: Boolean,
    val publishedAt: String?,
    val size: Long,
    /** The one installed. */
    val installed: Boolean,
    /** The version of this server: the one installed when none is chosen. */
    val server: Boolean,
    /** Whether it can be installed here; null: only known once it is downloaded. */
    val compatible: Boolean?,
    /** Why the server cannot run it, when it is the server that cannot. */
    val reason: String?,
    /** The plugins in use it would stop: it is refused as long as there is one. */
    val blockers: List<EngineBlocker>,
)

/**
 * The plugin engine as an option of the server: PluginEngine.jar is not part of it. An
 * administrator installs it, or removes it, from a client; without it the server has no plugin
 * support at all, neither on the disk nor in memory.
 *
 * It comes from a release of ThermoBox (same repository as the updates, SHA-256 published by
 * GitHub): that of this server, or another one the administrator chooses ([versions]), newer or
 * older. **A change of engine never breaks a plugin in use**: an engine that says it does not run
 * one of them is refused, and when one no longer starts all the same, the previous engine is put
 * back. A server without Internet: the file is put by hand
 * in `engine/` of the data folder, then installed the same way. A client never sends it: it is code
 * the server runs with all its rights, only someone with access to the machine may choose it.
 *
 * `engine/engine.json`: { file, version, sha256, size, installedAt, installedBy }; the file has a
 * new name at each installation, the one in use is never written over.
 */
class PluginEngineManager(
    private val directory: Path,
    private val config: () -> UpdateConfig,
    private val allowed: () -> Boolean,
    private val serverVersion: String = BuildInfo.text,
    private val releases: () -> GitHubReleases = { GitHubReleases(config()) },
    private val downloader: () -> Downloader = { Downloader(config()) },
    private val onReady: () -> Unit,
    private val onStop: () -> Unit,
    /** The plugins in use an engine would not run. */
    private val blockers: (PluginEngineInfo) -> List<EngineBlocker> = { emptyList() },
    /** The plugins that run now. */
    private val running: () -> Set<String> = { emptySet() },
) {
    private data class Installed(val file: String, val version: String, val sha256: String, val size: Long, val at: String, val by: String?)

    private val mapper = ObjectMapper()
    private val record: Path get() = directory.resolve("engine.json")
    private val dropped: Path get() = directory.resolve(FILE)

    @Volatile private var loaded: LoadedEngine? = null
    @Volatile private var installing = false
    @Volatile private var downloaded = 0L
    @Volatile private var total = 0L
    @Volatile private var error: String? = null

    /** The engine, null when it is not installed (or could not be loaded). */
    val engine: PluginEngine? get() = loaded?.engine

    /** What the engine installed says of itself; null without one. */
    @Volatile
    var info: PluginEngineInfo? = null
        private set

    fun status(): PluginEngineStatus {
        val i = read()
        return PluginEngineStatus(
            allowed = allowed(), installed = i != null, version = i?.version, running = loaded != null, installing = installing,
            downloaded = downloaded, total = total, error = error, size = i?.size, installedAt = i?.at, installedBy = i?.by,
            fileReady = Files.isRegularFile(dropped), folder = directory.toString(), serverVersion = serverVersion,
        )
    }

    /**
     * The versions published, newest first. The prereleases too on their channel, or when this
     * server is one.
     * @throws IOException GitHub does not answer
     */
    fun versions(): List<PluginEngineVersion> {
        val mine = Version.parse(serverVersion)
        val tests = config().channel == Channel.PRERELEASE || mine?.isPrerelease == true
        val installed = read()?.version
        return published()
            .mapNotNull { r -> Version.parse(r.tag)?.let { it to r } }
            .filter { (v, r) -> tests || !(r.prerelease || v.isPrerelease) }
            .sortedByDescending { it.first }
            .take(MAX_VERSIONS)
            .map { (v, r) ->
                val e = describe(r)
                val reason = e?.refusesServer()
                val stops = e?.let(blockers) ?: emptyList()
                PluginEngineVersion(
                    version = v.tag, prerelease = r.prerelease || v.isPrerelease, publishedAt = r.publishedAt?.toString(),
                    size = r.artifacts.first { it.name == FILE }.size,
                    installed = same(installed, v.tag), server = mine == v,
                    compatible = if (e == null) null else reason == null && stops.isEmpty(),
                    reason = reason, blockers = stops,
                )
            }
    }

    private data class Listed(val at: Instant, val releases: List<GitHubRelease>)

    @Volatile private var listed: Listed? = null
    private val described = ConcurrentHashMap<String, PluginEngineInfo>()

    /** The releases that have an engine; asked again after a few minutes (GitHub counts the requests). */
    private fun published(fresh: Boolean = false): List<GitHubRelease> {
        listed?.takeIf { !fresh && it.at.isAfter(Instant.now().minus(KEEP_LIST)) }?.let { return it.releases }
        val found = releases().list().filter { r -> !r.draft && r.artifacts.any { it.name == FILE } }
        listed = Listed(Instant.now(), found)
        return found
    }

    /** What the engine of [r] says of itself, read without downloading it; null when not published. */
    private fun describe(r: GitHubRelease): PluginEngineInfo? {
        val a = r.artifacts.firstOrNull { it.name == INFO_FILE && it.size in 1..MAX_INFO } ?: return null
        val key = a.sha256 ?: return null
        described[key]?.let { return it }
        return runCatching {
            Files.createDirectories(directory)
            val tmp = Files.createTempFile(directory, ".engine", ".properties")
            try {
                downloader().download(a, tmp)
                Files.newInputStream(tmp).use { PluginEngineFile.info(it) }
            } finally {
                Files.deleteIfExists(tmp)
            }
        }.getOrNull()?.also { described[key] = it }
    }

    private fun same(a: String?, b: String?): Boolean =
        a != null && b != null && (a.removePrefix("v") == b.removePrefix("v") || Version.parse(a).let { it != null && it == Version.parse(b) })

    /**
     * Loads the engine installed, if any, then lets the plugins start. After an update of the
     * server, an engine older than it is updated to its version, the previous one running
     * meanwhile; a newer one, chosen by the administrator, is kept.
     */
    fun start() {
        val i = read()
        clean(i)
        if (i == null || !allowed()) return
        val works = load(i)
        val mine = Version.parse(serverVersion) ?: return
        val its = Version.parse(i.version)
        if (its == null || its < mine || (!works && its != mine)) {
            println("Plugin engine: ${i.version} installed, this server is $serverVersion: updating it")
            install(i.by)
        }
    }

    fun stop() {
        loaded?.close()
        loaded = null
        info = null
    }

    /**
     * Installs the engine [version] (null: the file put in the folder when there is one, else this
     * server's version), in the background ([status] says where it is).
     * @throws IllegalArgumentException not a version number
     */
    @Synchronized
    fun install(by: String?, version: String? = null) {
        require(version == null || Version.parse(version) != null) { "Invalid version $version" }
        check(allowed()) { "Plugins are turned off on this server (THERMOBOX_PLUGINS=false)" }
        if (installing) return
        installing = true
        error = null
        downloaded = 0
        total = 0
        Thread({
            try {
                fetchAndSwitch(by, version)
            } catch (e: Throwable) {
                error = (e.message ?: e.javaClass.simpleName).take(500)
                System.err.println("Plugin engine not installed: $error")
            } finally {
                installing = false
            }
        }, "plugin-engine-install").apply { isDaemon = true }.start()
    }

    /** Removes the engine. The plugins stop but stay on the disk, with their settings and their tables. */
    @Synchronized
    fun remove() {
        check(!installing) { "The engine is being installed: wait for the end" }
        onStop()
        stop()
        Files.deleteIfExists(record)
        error = null
        clean(null)
    }

    /** Refuses an engine this server, or a plugin in use, cannot do with. */
    private fun accept(e: PluginEngineInfo) {
        e.refusesServer()?.let { throw IOException(it) }
        val stops = blockers(e)
        if (stops.isNotEmpty()) {
            throw IOException("PluginEngine ${e.version} is refused, plugins in use are not compatible: " + stops.joinToString("; ") { "${it.name} ${it.version} (${it.reason})" })
        }
    }

    private fun fetchAndSwitch(by: String?, version: String?) {
        Files.createDirectories(directory)
        val tmp = Files.createTempFile(directory, ".engine", ".tmp")
        try {
            val fromFile = Files.isRegularFile(dropped) && (version == null || same(PluginEngineFile.info(dropped)?.version, version))
            if (fromFile) {
                Files.copy(dropped, tmp, StandardCopyOption.REPLACE_EXISTING)
            } else {
                val release = release(version)
                val artifact = release.artifacts.first { it.name == FILE }
                // Before downloading 40 MB for nothing, when the release says enough
                describe(release)?.let(::accept)
                total = artifact.size
                downloader().download(artifact, tmp) { downloaded = it }
            }
            val found = PluginEngineFile.info(tmp) ?: throw IOException("$FILE is not a ThermoBox plugin engine")
            accept(found)
            // Tried before anything is replaced: a plugin started and called, on this Java
            PluginEngineFile.load(tmp).use { ServerPlugins.selfTest(it.engine) }

            val sha = Downloader.sha256(tmp)
            val name = "PluginEngine-${sha.take(12)}.jar"
            val previous = read()
            val target = directory.resolve(name)
            if (!Files.isRegularFile(target) || Downloader.sha256(target) != sha) Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            val now = Installed(name, found.version, sha, Files.size(target), Instant.now().toString(), by ?: previous?.by)

            synchronized(this) {
                val before = running()
                onStop()
                stop()
                write(now)
                val works = load(now)
                val lost = before - running()
                if (previous != null && previous.file != now.file && (!works || lost.isNotEmpty())) {
                    val why = if (works) "these plugins no longer started: ${lost.sorted().joinToString()}" else error
                    onStop()
                    stop()
                    write(previous)
                    load(previous)
                    clean(previous)
                    throw IOException("PluginEngine ${found.version} was not kept, ${previous.version} is back: $why")
                }
            }
            if (fromFile) Files.deleteIfExists(dropped)
            clean(now)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    /** The release of the engine [version], this server's by default. */
    private fun release(version: String?): GitHubRelease {
        val wanted = version ?: serverVersion
        if (Version.parse(wanted) == null) {
            throw IOException("This server is a development build: choose a version, or put its $FILE (deploy/$FILE) in $directory, then install")
        }
        return published(fresh = true).firstOrNull { same(it.tag, wanted) }
            ?: throw IOException("No PluginEngine $wanted in ${config().repository}: put $FILE in $directory, then install")
    }

    /** False when it could not ([error] says why). */
    private fun load(i: Installed): Boolean {
        val jar = directory.resolve(i.file)
        try {
            if (!Files.isRegularFile(jar)) throw IOException("${i.file} is missing: install it again")
            if (Downloader.sha256(jar) != i.sha256) throw IOException("${i.file} was changed on the disk: install it again")
            loaded = PluginEngineFile.load(jar)
            info = PluginEngineFile.info(jar)
            error = null
            println("Plugin engine: ${i.version}")
            onReady()
            return true
        } catch (e: Exception) {
            error = (e.message ?: e.javaClass.simpleName).take(500)
            System.err.println("Plugin engine not loaded: $error")
            return false
        }
    }

    private fun read(): Installed? = runCatching {
        if (!Files.isRegularFile(record)) return null
        val n = mapper.readTree(record.toFile())
        val file = n.path("file").asText("")
        require(NAME.matches(file))
        Installed(file, n.path("version").asText(""), n.path("sha256").asText(""), n.path("size").asLong(0), n.path("installedAt").asText(""), n.path("installedBy").takeUnless { it.isNull || it.isMissingNode }?.asText())
    }.getOrNull()

    private fun write(i: Installed) {
        val n = mapper.createObjectNode()
            .put("file", i.file).put("version", i.version).put("sha256", i.sha256).put("size", i.size)
            .put("installedAt", i.at).put("installedBy", i.by)
        val tmp = Files.createTempFile(directory, ".engine", ".json")
        Files.write(tmp, mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(n))
        Files.move(tmp, record, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Removes the engines no longer used; one Windows still holds goes at the next start. */
    private fun clean(keep: Installed?) {
        if (!Files.isDirectory(directory)) return
        Files.list(directory).use { l ->
            l.filter { f -> NAME.matches(f.fileName.toString()) && f.fileName.toString() != keep?.file }
                .forEach { runCatching { Files.deleteIfExists(it) } }
        }
    }

    companion object {
        const val FILE = "PluginEngine.jar"
        /** Published next to it: what it says of itself, a few lines. */
        const val INFO_FILE = "PluginEngine.properties"
        private const val MAX_INFO = 10_000L
        private const val MAX_VERSIONS = 20
        private val KEEP_LIST: Duration = Duration.ofMinutes(5)
        private val NAME = Regex("PluginEngine-[0-9a-f]{12}\\.jar")
    }
}
