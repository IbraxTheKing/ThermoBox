package ax.ibr.thermobox.restserver.source

import ax.ibr.thermobox.common.config.ServerEnvironment
import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.business.update.UpdateConfig
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Where the sources of this server are (AGPL-3.0, section 13: whoever uses a modified ThermoBox
 * over the network can get its sources).
 *
 * In order: what an ADMIN set (`branding/source.properties` of the data folder: their fork, with a
 * note on what it changes), else `THERMOBOX_SOURCE_URL`, else the repository the build was made
 * from (BuildInfo, written by the workflows), the official one by default.
 */
class SourceCode(private val directory: Path, private val environment: Map<String, String> = ServerEnvironment.variables) {

    /** What an ADMIN set: its URL and its note, both null when nothing. */
    data class Custom(val url: String?, val note: String?)

    private val file: Path get() = directory.resolve("branding").resolve("source.properties")

    fun custom(): Custom {
        if (!Files.isRegularFile(file)) return Custom(null, null)
        val p = Properties()
        runCatching { Files.newBufferedReader(file).use { p.load(it) } }
        return Custom(p.getProperty("url")?.let { cleanUrl(it) }, p.getProperty("note")?.let { cleanNote(it) })
    }

    /** The URL shown to the users. */
    fun url(): String = custom().url
        ?: environment["THERMOBOX_SOURCE_URL"]?.let { runCatching { cleanUrl(it) }.getOrNull() }
        ?: BuildInfo.source

    /** Where the URL comes from: admin, environment or build. */
    fun origin(): String = when {
        custom().url != null -> "admin"
        environment["THERMOBOX_SOURCE_URL"]?.let { runCatching { cleanUrl(it) }.getOrNull() } != null -> "environment"
        else -> "build"
    }

    /**
     * Saves the URL of the sources and a note (what the fork changes); a blank URL removes both.
     * @throws IllegalArgumentException if the URL is not an http(s) address or the note too long
     */
    @Synchronized
    fun set(url: String?, note: String?): Custom {
        val u = url?.takeIf { it.isNotBlank() }?.let { cleanUrl(it) }
        if (u == null) {
            Files.deleteIfExists(file)
            return Custom(null, null)
        }
        val n = note?.let { cleanNote(it) }
        Files.createDirectories(file.parent)
        val p = Properties().apply {
            setProperty("url", u)
            if (n != null) setProperty("note", n)
        }
        val tmp = file.resolveSibling("source.properties.tmp")
        Files.newBufferedWriter(tmp).use { p.store(it, "Sources of this ThermoBox server (AGPL-3.0)") }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return Custom(u, n)
    }

    companion object {
        const val LICENSE = "AGPL-3.0"
        const val MAX_URL = 300
        const val MAX_NOTE = 500

        /**
         * [url] as kept: an absolute http(s) address, without its trailing slash.
         * @throws IllegalArgumentException otherwise
         */
        fun cleanUrl(url: String): String {
            val u = url.trim().trimEnd('/')
            require(u.length <= MAX_URL) { "The address of the sources must not exceed $MAX_URL characters." }
            val uri = runCatching { URI(u) }.getOrNull()
            require(uri != null && uri.scheme?.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                "The address of the sources must be an http(s) address, such as https://github.com/you/ThermoBox."
            }
            return u
        }

        fun cleanNote(note: String): String? {
            val n = note.trim().takeIf { it.isNotEmpty() } ?: return null
            require(n.none { Character.isISOControl(it) && it != '\n' }) { "The note must not contain control characters." }
            require(n.codePointCount(0, n.length) <= MAX_NOTE) { "The note must not exceed $MAX_NOTE characters." }
            return n
        }

        /** Link to the commit of the build in [url], when it is a GitHub, GitLab or Gitea repository. */
        fun commitUrl(url: String, commit: String?): String? {
            commit ?: return null
            val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return null
            return when {
                host == "github.com" || host.startsWith("gitea.") || host == "codeberg.org" -> "$url/tree/$commit"
                host == "gitlab.com" || host.startsWith("gitlab.") -> "$url/-/tree/$commit"
                else -> null
            }
        }

        /** The one of the server, in the data folder (THERMOBOX_DATA_DIR). */
        val instance: SourceCode by lazy {
            SourceCode(runCatching { UpdateConfig.fromEnvironment().directory }.getOrElse { Path.of(System.getProperty("user.home"), ".thermobox") })
        }
    }
}
