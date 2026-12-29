package ax.ibr.thermobox.business.plugins

import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.business.update.Downloader
import ax.ibr.thermobox.business.update.GitHubReleases
import ax.ibr.thermobox.business.update.UpdateConfig
import ax.ibr.thermobox.common.update.Artifact
import ax.ibr.thermobox.common.update.Version
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.Properties
import java.util.ServiceLoader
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

    /** The version written in the jar by its build; null for a file that is not a plugin engine. */
    fun version(jar: Path): String? = runCatching {
        JarFile(jar.toFile()).use { j ->
            val entry = j.getEntry("thermobox-plugin-engine.properties") ?: return null
            Properties().apply { j.getInputStream(entry).use { load(it) } }.getProperty("version")?.trim()?.ifEmpty { null }
        }
    }.getOrNull()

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
            if (engine.api != PluginEngine.API) {
                throw IOException("This PluginEngine is made for another version of ThermoBox (API ${engine.api}, this server: ${PluginEngine.API})")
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

/**
 * The plugin engine as an option of the server: PluginEngine.jar is not part of it. An
 * administrator installs it, or removes it, from a client; without it the server has no plugin
 * support at all, neither on the disk nor in memory.
 *
 * It comes from the release of ThermoBox this server is (same repository as the updates, SHA-256
 * published by GitHub), so the two always match. A server without Internet: the file is put by hand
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

    fun status(): PluginEngineStatus {
        val i = read()
        return PluginEngineStatus(
            allowed = allowed(), installed = i != null, version = i?.version, running = loaded != null, installing = installing,
            downloaded = downloaded, total = total, error = error, size = i?.size, installedAt = i?.at, installedBy = i?.by,
            fileReady = Files.isRegularFile(dropped), folder = directory.toString(), serverVersion = serverVersion,
        )
    }

    /**
     * Loads the engine installed, if any, then lets the plugins start. After an update of the
     * server, the engine of the new version is downloaded; the previous one runs meanwhile when it
     * can (same [PluginEngine.API]).
     */
    fun start() {
        val i = read()
        clean(i)
        if (i == null || !allowed()) return
        load(i)
        if (i.version != serverVersion && Version.parse(serverVersion) != null) {
            println("Plugin engine: ${i.version} installed, this server is $serverVersion: updating it")
            install(i.by)
        }
    }

    fun stop() {
        loaded?.close()
        loaded = null
    }

    /**
     * Installs the engine of this server's version, in the background ([status] says where it is):
     * the file put in the folder when there is one, else the one of the release.
     */
    @Synchronized
    fun install(by: String?) {
        check(allowed()) { "Plugins are turned off on this server (THERMOBOX_PLUGINS=false)" }
        if (installing) return
        installing = true
        error = null
        downloaded = 0
        total = 0
        Thread({
            try {
                fetchAndSwitch(by)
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

    private fun fetchAndSwitch(by: String?) {
        Files.createDirectories(directory)
        val tmp = Files.createTempFile(directory, ".engine", ".tmp")
        try {
            val fromFile = Files.isRegularFile(dropped)
            if (fromFile) {
                Files.copy(dropped, tmp, StandardCopyOption.REPLACE_EXISTING)
            } else {
                val artifact = artifact()
                total = artifact.size
                downloader().download(artifact, tmp) { downloaded = it }
            }
            val version = PluginEngineFile.version(tmp) ?: throw IOException("$FILE is not a ThermoBox plugin engine")
            // Tried before anything is replaced: a plugin started and called, on this Java
            PluginEngineFile.load(tmp).use { ServerPlugins.selfTest(it.engine) }

            val sha = Downloader.sha256(tmp)
            val name = "PluginEngine-${sha.take(12)}.jar"
            val previous = read()
            val target = directory.resolve(name)
            if (!Files.isRegularFile(target) || Downloader.sha256(target) != sha) Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            val now = Installed(name, version, sha, Files.size(target), Instant.now().toString(), by ?: previous?.by)

            synchronized(this) {
                onStop()
                stop()
                write(now)
                load(now)
            }
            if (fromFile) Files.deleteIfExists(dropped)
            clean(now)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    /** PluginEngine.jar of the release this server is. */
    private fun artifact(): Artifact {
        if (Version.parse(serverVersion) == null) {
            throw IOException("This server is a development build: put its $FILE (deploy/$FILE) in $directory, then install")
        }
        val release = releases().list().firstOrNull { it.tag.removePrefix("v") == serverVersion.removePrefix("v") }
            ?: throw IOException("Release $serverVersion not found in ${config().repository}: put $FILE in $directory, then install")
        return release.artifacts.firstOrNull { it.name == FILE }
            ?: throw IOException("Release $serverVersion has no $FILE")
    }

    private fun load(i: Installed) {
        val jar = directory.resolve(i.file)
        try {
            if (!Files.isRegularFile(jar)) throw IOException("${i.file} is missing: install it again")
            if (Downloader.sha256(jar) != i.sha256) throw IOException("${i.file} was changed on the disk: install it again")
            loaded = PluginEngineFile.load(jar)
            error = null
            println("Plugin engine: ${i.version}")
            onReady()
        } catch (e: Exception) {
            error = (e.message ?: e.javaClass.simpleName).take(500)
            System.err.println("Plugin engine not loaded: $error")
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
        private val NAME = Regex("PluginEngine-[0-9a-f]{12}\\.jar")
    }
}
