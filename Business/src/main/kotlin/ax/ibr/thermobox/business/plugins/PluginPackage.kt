package ax.ibr.thermobox.business.plugins

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A server plugin's archive (`.tbsplugin`, a zip): plugin.json at its root, the server code
 * ([PluginManifest.main]) and, if any, the folder of the client part. Read in memory only, never
 * unpacked on the disk: no path of the archive can write anywhere.
 */
class PluginPackage private constructor(
    val manifest: PluginManifest,
    val files: Map<String, ByteArray>,
    /** SHA-256 of the archive, in hexadecimal. */
    val sha256: String,
    val bytes: ByteArray,
) {
    /** The server code. */
    val main: String get() = String(files.getValue(manifest.main), Charsets.UTF_8)

    /**
     * The client part, as a client plugin archive (`.tbplugin`): the files of the client folder,
     * at the root. Null without one.
     */
    val clientArchive: ByteArray? by lazy {
        val folder = manifest.client ?: return@lazy null
        val prefix = "$folder/"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((path, data) in files.toSortedMap()) {
                if (!path.startsWith(prefix)) continue
                val e = ZipEntry(path.removePrefix(prefix))
                e.time = 0
                zip.putNextEntry(e)
                zip.write(data)
                zip.closeEntry()
            }
        }
        out.toByteArray()
    }

    val clientSha256: String? by lazy { clientArchive?.let(::sha256) }

    companion object {
        const val MAX_BYTES = 5 * 1024 * 1024
        const val MAX_FILES = 200
        private const val MAX_UNPACKED = 20L * 1024 * 1024

        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /** @throws IllegalArgumentException with what is wrong, for the administrator */
        fun read(bytes: ByteArray): PluginPackage {
            require(bytes.size <= MAX_BYTES) { "The archive is larger than ${MAX_BYTES / 1024 / 1024} MB" }
            require(bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) { "The file is not a plugin archive (zip)" }
            val files = LinkedHashMap<String, ByteArray>()
            var total = 0L
            try {
                ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                    while (true) {
                        val e = zip.nextEntry ?: break
                        if (e.isDirectory) continue
                        val name = e.name.replace('\\', '/')
                        require(!name.startsWith("/") && name.split('/').none { it == ".." || it == "." }) { "The archive holds a forbidden path: ${e.name}" }
                        if (name.startsWith("__MACOSX/") || name.endsWith("/.DS_Store") || name == ".DS_Store") continue
                        require(files.size < MAX_FILES) { "The archive holds more than $MAX_FILES files" }
                        val buf = ByteArrayOutputStream()
                        val chunk = ByteArray(16 * 1024)
                        while (true) {
                            val n = zip.read(chunk)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_UNPACKED) { "The archive is larger than ${MAX_UNPACKED / 1024 / 1024} MB once unpacked" }
                            buf.write(chunk, 0, n)
                        }
                        require(name !in files) { "The archive holds $name twice" }
                        files[name] = buf.toByteArray()
                    }
                }
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (e: Exception) {
                throw IllegalArgumentException("The archive cannot be read: ${e.message}")
            }
            // An archive made of a folder: plugin.json one level down
            if ("plugin.json" !in files) {
                val roots = files.keys.map { it.substringBefore('/') }.toSet()
                if (roots.size == 1 && "${roots.first()}/plugin.json" in files) {
                    val prefix = roots.first() + "/"
                    val moved = files.mapKeys { it.key.removePrefix(prefix) }
                    files.clear()
                    files.putAll(moved)
                }
            }
            val manifestBytes = files["plugin.json"] ?: throw IllegalArgumentException("The archive has no plugin.json at its root")
            val manifest = PluginManifest.parse(manifestBytes)
            require(manifest.main in files) { "The archive has no ${manifest.main} (main of plugin.json)" }
            manifest.client?.let { c ->
                require(files.keys.any { it.startsWith("$c/") }) { "The archive has no $c folder (client of plugin.json)" }
                require("$c/manifest.json" in files) { "The client part has no manifest.json ($c/manifest.json)" }
            }
            return PluginPackage(manifest, files, sha256(bytes), bytes)
        }
    }
}
