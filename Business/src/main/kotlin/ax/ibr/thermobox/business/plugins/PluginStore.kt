package ax.ibr.thermobox.business.plugins

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant

/** What the administrator decided for an installed plugin. */
data class PluginState(
    val id: String,
    val enabled: Boolean,
    /** The permissions approved, those of the approved version. */
    val permissions: Set<String>,
    /** The sites approved. */
    val network: List<String>,
    val settings: Map<String, Any>,
    /** SHA-256 of the approved archive: a file changed on the disk is not run. */
    val sha256: String,
    val approvedAt: String,
    val approvedBy: String?,
)

/**
 * The server plugins on the disk, in `plugins/` of the data folder (THERMOBOX_DATA_DIR):
 * - `plugins/<id>/package.tbsplugin`: the approved archive;
 * - `plugins/<id>/pending.tbsplugin`: an archive sent and not approved yet;
 * - `plugins/state.json`: what was approved, enabled, set.
 * Every file is written whole then moved in place: a stop in the middle never leaves half a file.
 */
class PluginStore(private val directory: Path) {

    private val mapper = ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)
    private val stateFile: Path get() = directory.resolve("state.json")

    private fun folder(id: String): Path {
        require(PluginManifest.ID.matches(id)) { "Invalid plugin id" }
        return directory.resolve(id)
    }

    fun packageFile(id: String): Path = folder(id).resolve("package.tbsplugin")
    fun pendingFile(id: String): Path = folder(id).resolve("pending.tbsplugin")

    @Synchronized
    fun states(): Map<String, PluginState> {
        if (!Files.isRegularFile(stateFile)) return emptyMap()
        val root = try {
            mapper.readTree(stateFile.toFile())
        } catch (e: Exception) {
            System.err.println("[plugins] ${stateFile} cannot be read, no plugin is started: ${e.message}")
            return emptyMap()
        }
        val out = LinkedHashMap<String, PluginState>()
        root.path("plugins").properties().forEach { (id, s) ->
            if (!PluginManifest.ID.matches(id)) return@forEach
            @Suppress("UNCHECKED_CAST")
            val settings = (mapper.treeToValue(s.path("settings"), Map::class.java) as? Map<String, Any>) ?: emptyMap()
            out[id] = PluginState(
                id = id,
                enabled = s.path("enabled").asBoolean(false),
                permissions = s.path("permissions").map { it.asText() }.toSet(),
                network = s.path("network").map { it.asText() },
                settings = settings,
                sha256 = s.path("sha256").asText(""),
                approvedAt = s.path("approvedAt").asText(""),
                approvedBy = s.path("approvedBy").takeUnless { it.isMissingNode || it.isNull }?.asText(),
            )
        }
        return out
    }

    fun state(id: String): PluginState? = states()[id]

    @Synchronized
    fun save(state: PluginState) = write(states() + (state.id to state))

    @Synchronized
    fun forget(id: String) = write(states() - id)

    private fun write(states: Map<String, PluginState>) {
        val root = mapper.createObjectNode()
        root.put("format", 1)
        val plugins = root.putObject("plugins")
        for ((id, s) in states.toSortedMap()) {
            val n = plugins.putObject(id)
            n.put("enabled", s.enabled)
            n.set<com.fasterxml.jackson.databind.JsonNode>("permissions", mapper.valueToTree(s.permissions.sorted()))
            n.set<com.fasterxml.jackson.databind.JsonNode>("network", mapper.valueToTree(s.network))
            n.set<com.fasterxml.jackson.databind.JsonNode>("settings", mapper.valueToTree(s.settings))
            n.put("sha256", s.sha256)
            n.put("approvedAt", s.approvedAt)
            n.put("approvedBy", s.approvedBy)
        }
        atomically(stateFile, mapper.writeValueAsBytes(root))
    }

    fun readPackage(id: String): PluginPackage? = read(packageFile(id))
    fun readPending(id: String): PluginPackage? = read(pendingFile(id))

    private fun read(file: Path): PluginPackage? {
        if (!Files.isRegularFile(file)) return null
        return PluginPackage.read(Files.readAllBytes(file))
    }

    fun savePending(pkg: PluginPackage) = atomically(pendingFile(pkg.manifest.id), pkg.bytes)

    fun dropPending(id: String) {
        Files.deleteIfExists(pendingFile(id))
    }

    /** The pending archive becomes the one that runs. */
    fun promote(id: String) {
        val pending = pendingFile(id)
        Files.move(pending, packageFile(id), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** The ids of the plugins that have an archive pending approval. */
    fun pendingIds(): List<String> {
        if (!Files.isDirectory(directory)) return emptyList()
        return Files.list(directory).use { s ->
            s.filter { Files.isDirectory(it) && PluginManifest.ID.matches(it.fileName.toString()) && Files.isRegularFile(it.resolve("pending.tbsplugin")) }
                .map { it.fileName.toString() }.sorted().toList()
        }
    }

    fun removeFiles(id: String) {
        val f = folder(id)
        if (!Files.isDirectory(f)) return
        Files.walk(f).use { s -> s.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }

    private fun atomically(file: Path, bytes: ByteArray) {
        Files.createDirectories(file.parent)
        val tmp = Files.createTempFile(file.parent, ".${file.fileName}", ".tmp")
        try {
            Files.write(tmp, bytes)
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    companion object {
        fun now(): String = Instant.now().toString()
    }
}
