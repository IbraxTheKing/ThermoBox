package ax.ibr.thermobox.common.config

import java.nio.file.Files
import java.nio.file.Path

/**
 * The environment variables of the server, with their values given as files: for any variable
 * `THERMOBOX_X`, `THERMOBOX_X_FILE=/run/secrets/x` reads the value from that file. This is how
 * Docker gives secrets: nothing in docker-compose.yml, in `.env` nor in `docker inspect`.
 *
 * The end-of-line characters at the end of the file are dropped. A file that cannot be read, or a
 * variable given both ways, stops the server at its start: a missing secret never goes unnoticed.
 * The messages name the variable and the file, never the value.
 */
object ServerEnvironment {

    private const val PREFIX = "THERMOBOX_"
    private const val SUFFIX = "_FILE"
    private const val MAX_BYTES = 64 * 1024L

    /** Those of this process. */
    val variables: Map<String, String> by lazy { resolve(System.getenv()) }

    /** @throws IllegalStateException a file that cannot be read, or a variable given both ways */
    fun resolve(env: Map<String, String>): Map<String, String> {
        val files = env.filter { (k, v) -> k.startsWith(PREFIX) && k.endsWith(SUFFIX) && k.length > PREFIX.length + SUFFIX.length && v.isNotBlank() }
        if (files.isEmpty()) return env
        val out = HashMap(env)
        for ((key, path) in files) {
            val name = key.removeSuffix(SUFFIX)
            // Empty: how docker-compose.yml passes a variable that was not given
            check(env[name].isNullOrEmpty()) { "$name and $key are both set: keep one" }
            val value = try {
                val file = Path.of(path.trim())
                check(Files.size(file) <= MAX_BYTES) { "too large" }
                Files.readString(file).trimEnd('\r', '\n')
            } catch (e: Exception) {
                throw IllegalStateException("$key: ${path.trim()} cannot be read (${e.javaClass.simpleName})")
            }
            check(value.isNotEmpty()) { "$key: ${path.trim()} is empty" }
            out[name] = value
        }
        return out
    }
}
