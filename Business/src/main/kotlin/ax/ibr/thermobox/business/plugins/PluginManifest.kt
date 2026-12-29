package ax.ibr.thermobox.business.plugins

import ax.ibr.thermobox.persistence.plugins.PluginColumn
import ax.ibr.thermobox.persistence.plugins.PluginColumnType
import ax.ibr.thermobox.persistence.plugins.PluginTable
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper

/** What a server plugin may do; the administrator approves each of them before it runs. */
enum class PluginPermission(val key: String, val label: String) {
    ROOMS_READ("rooms.read", "Read the buildings, floors and rooms (names and links)"),
    CLIMATE_READ("climate.read", "Read the temperatures and setpoints"),
    STORAGE("storage", "Keep data in its own tables of the database"),
    NETWORK("network", "Reach the Internet sites listed"),
    TASKS("tasks", "Run tasks at regular intervals"),
    ROUTES("routes", "Answer the clients (its own /api/v2/plugin-api/<id>/… addresses)"),
    CLIENT("client", "Send a part to the clients that accept server plugins");

    companion object {
        fun of(key: String): PluginPermission = entries.firstOrNull { it.key == key }
            ?: throw IllegalArgumentException("Unknown permission \"$key\": ${entries.joinToString { it.key }}")
    }
}

/** A setting of the plugin the administrator fills in (an API key, a place, a threshold…). */
data class PluginSetting(
    val key: String,
    val label: String,
    val type: String,
    val default: Any?,
    val description: String?,
    val secret: Boolean,
)

/**
 * The plugin.json at the root of a server plugin's archive. Everything a plugin may do is said
 * here, and only here: the server refuses the rest at run time.
 *
 * ```json
 * {
 *   "id": "ax.ibr.weather", "name": "Météo", "version": "1.0.0",
 *   "description": "…", "author": "…", "license": "AGPL-3.0", "homepage": "https://…",
 *   "minServer": "27.1",
 *   "engine": "27.1",                  or { "min": "27.1", "max": "27.6" }
 *   "main": "server.js",
 *   "permissions": ["rooms.read", "storage", "network", "tasks", "routes", "client"],
 *   "network": ["api.open-meteo.com"],
 *   "tables": { "weather": { "columns": { "room": "integer", "at": "datetime", "temperature": "number" },
 *                            "indexes": [["room", "at"]] } },
 *   "settings": [{ "key": "latitude", "label": "Latitude", "type": "number", "default": 49.44 }],
 *   "client": "client"
 * }
 * ```
 */
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String?,
    val author: String?,
    val license: String?,
    val homepage: String?,
    val minServer: String?,
    /** The PluginEngine versions it works with; null: an archive older than this declaration. */
    val engine: EngineRange?,
    val main: String,
    val permissions: Set<PluginPermission>,
    val network: List<String>,
    val tables: List<PluginTable>,
    val settings: List<PluginSetting>,
    /** Folder of the archive that holds the client part (a client plugin: its own plugin.json, its main.js…), or null. */
    val client: String?,
) {
    fun has(p: PluginPermission): Boolean = p in permissions

    /** Whether [host] is one of the sites the plugin asked for (`*.example.org`: its subdomains). */
    fun allowsHost(host: String): Boolean = hostAllowed(network, host)

    companion object {
        val ID = Regex("^[a-z0-9]+(\\.[a-z0-9-]+)+$")
        private val VERSION = Regex("^\\d{1,4}(\\.\\d{1,4}){0,3}(-[0-9A-Za-z.-]{1,30})?$")
        private val HOST = Regex("^(\\*\\.)?([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")
        private val SETTING_KEY = Regex("^[a-zA-Z][a-zA-Z0-9_]{0,39}$")
        private val SETTING_TYPES = setOf("string", "text", "number", "integer", "boolean")
        private val PATH = Regex("^[A-Za-z0-9_][A-Za-z0-9_.-]*(/[A-Za-z0-9_][A-Za-z0-9_.-]*)*$")
        private val mapper = ObjectMapper()

        fun hostAllowed(list: Collection<String>, host: String): Boolean {
            val h = host.lowercase().trimEnd('.')
            return list.any { p -> if (p.startsWith("*.")) h.endsWith(p.substring(1)) && h.length > p.length - 1 else h == p }
        }

        /** @throws IllegalArgumentException with what is wrong, for the administrator */
        fun parse(json: ByteArray): PluginManifest {
            val root = try {
                mapper.readTree(json)
            } catch (e: Exception) {
                throw IllegalArgumentException("plugin.json is not valid JSON: ${e.message}")
            }
            require(root != null && root.isObject) { "plugin.json must be a JSON object" }
            fun text(name: String, max: Int, required: Boolean = false): String? {
                val v = root.get(name)
                if (v == null || v.isNull) {
                    require(!required) { "plugin.json: \"$name\" is required" }
                    return null
                }
                require(v.isTextual) { "plugin.json: \"$name\" must be a string" }
                val t = v.asText().trim()
                require(t.length <= max) { "plugin.json: \"$name\" is longer than $max characters" }
                require(!required || t.isNotEmpty()) { "plugin.json: \"$name\" is empty" }
                return t.ifEmpty { null }
            }

            val id = text("id", 100, true)!!
            require(ID.matches(id)) { "plugin.json: id \"$id\" must look like ax.example.name (lowercase letters, digits, dots and dashes)" }
            val version = text("version", 40, true)!!
            require(VERSION.matches(version)) { "plugin.json: version \"$version\" must look like 1.0.0" }
            val main = text("main", 120) ?: "server.js"
            require(PATH.matches(main) && main.endsWith(".js")) { "plugin.json: main must be the path of a .js file of the archive" }
            val homepage = text("homepage", 300)?.also {
                require(it.startsWith("https://") || it.startsWith("http://")) { "plugin.json: homepage must be an http(s) address" }
            }
            val minServer = text("minServer", 20)?.also {
                require(Regex("^\\d{2}\\.\\d{1,2}(\\.\\d{1,4})?$").matches(it)) { "plugin.json: minServer must look like 27.1" }
            }

            val engine = engine(root.get("engine"))

            val permissions = list(root, "permissions").map { PluginPermission.of(it) }.toSet()

            val network = list(root, "network").map { it.trim().lowercase() }.distinct()
            require(network.size <= 20) { "plugin.json: 20 sites at most in network" }
            for (h in network) require(HOST.matches(h)) { "plugin.json: \"$h\" is not a host name (example.org or *.example.org, no address or port)" }
            require(network.isEmpty() || PluginPermission.NETWORK in permissions) { "plugin.json: sites in network need the \"network\" permission" }
            require(network.isNotEmpty() || PluginPermission.NETWORK !in permissions) { "plugin.json: the \"network\" permission needs the sites in network" }

            val tables = tables(root.get("tables"))
            require(tables.isEmpty() || PluginPermission.STORAGE in permissions) { "plugin.json: tables need the \"storage\" permission" }

            val settings = settings(root.get("settings"))

            val client = text("client", 120)?.trimEnd('/')?.also {
                require(PATH.matches(it)) { "plugin.json: client must be the path of a folder of the archive" }
            }
            require(client == null || PluginPermission.CLIENT in permissions) { "plugin.json: a client part needs the \"client\" permission" }

            return PluginManifest(
                id = id,
                name = text("name", 80, true)!!,
                version = version,
                description = text("description", 1000),
                author = text("author", 120),
                license = text("license", 60),
                homepage = homepage,
                minServer = minServer,
                engine = engine,
                main = main,
                permissions = permissions,
                network = network,
                tables = tables,
                settings = settings,
                client = client,
            )
        }

        private val ENGINE = Regex("^\\d{2}\\.\\d{1,2}(\\.\\d{1,4})?$")

        /** « 27.1 », or { min, max }. */
        private fun engine(node: JsonNode?): EngineRange? {
            if (node == null || node.isNull) return null
            fun version(n: JsonNode?, name: String): String? {
                if (n == null || n.isNull) return null
                require(n.isTextual && ENGINE.matches(n.asText().trim())) { "plugin.json: $name must be a PluginEngine version, like \"27.1\"" }
                return n.asText().trim()
            }
            if (node.isTextual) return EngineRange(version(node, "engine")!!)
            require(node.isObject) { "plugin.json: engine must be \"27.1\" or { \"min\": \"27.1\", \"max\": \"27.6\" }" }
            val min = requireNotNull(version(node.get("min"), "engine.min")) { "plugin.json: engine.min is required" }
            val max = version(node.get("max"), "engine.max")
            if (max != null) {
                val a = min.split('.').map { it.toInt() }
                val b = max.split('.').map { it.toInt() }
                val order = b.indices.firstNotNullOfOrNull { i -> b[i].compareTo(a.getOrElse(i) { 0 }).takeIf { it != 0 } } ?: 0
                require(order >= 0) { "plugin.json: engine.max is before engine.min" }
            }
            return EngineRange(min, max)
        }

        private fun list(root: JsonNode, name: String): List<String> {
            val v = root.get(name) ?: return emptyList()
            if (v.isNull) return emptyList()
            require(v.isArray && v.all { it.isTextual }) { "plugin.json: \"$name\" must be a list of strings" }
            return v.map { it.asText() }
        }

        private fun tables(node: JsonNode?): List<PluginTable> {
            if (node == null || node.isNull) return emptyList()
            require(node.isObject) { "plugin.json: \"tables\" must be an object (name → table)" }
            return node.properties().map { (name, t) ->
                require(t.isObject) { "plugin.json: table $name must be an object" }
                val columns = t.get("columns")
                require(columns != null && columns.isObject) { "plugin.json: table $name needs its \"columns\" (name → type)" }
                val cols = columns.properties().map { (c, type) ->
                    require(type.isTextual) { "plugin.json: table $name, column $c: the type is a string" }
                    PluginColumn(c, PluginColumnType.of(type.asText()))
                }
                val indexes = t.get("indexes")?.takeUnless { it.isNull }?.let { ix ->
                    require(ix.isArray && ix.all { i -> i.isArray && i.all { it.isTextual } }) { "plugin.json: table $name, indexes: a list of lists of columns" }
                    ix.map { i -> i.map { it.asText() } }
                } ?: emptyList()
                require(indexes.size <= 5) { "plugin.json: table $name: 5 indexes at most" }
                PluginTable(name, cols, indexes)
            }
        }

        private fun settings(node: JsonNode?): List<PluginSetting> {
            if (node == null || node.isNull) return emptyList()
            require(node.isArray) { "plugin.json: \"settings\" must be a list" }
            require(node.size() <= 30) { "plugin.json: 30 settings at most" }
            val out = node.map { s ->
                require(s.isObject) { "plugin.json: each setting is an object" }
                val key = s.path("key").asText("")
                require(SETTING_KEY.matches(key)) { "plugin.json: setting key \"$key\" is not valid" }
                val type = s.path("type").asText("string")
                require(type in SETTING_TYPES) { "plugin.json: setting $key: type ${SETTING_TYPES.joinToString()}" }
                val default = s.get("default")?.takeUnless { it.isNull }?.let { mapper.treeToValue(it, Any::class.java) }
                PluginSetting(
                    key = key,
                    label = s.path("label").asText(key).take(80),
                    type = type,
                    default = default?.let { PluginSettings.convert(type, it, key) },
                    description = s.get("description")?.asText()?.take(300),
                    secret = s.path("secret").asBoolean(false),
                )
            }
            require(out.map { it.key }.toSet().size == out.size) { "plugin.json: a setting is declared twice" }
            return out
        }
    }
}

/** The values of the settings of a plugin, checked against what it declares. */
object PluginSettings {
    fun convert(type: String, v: Any, key: String): Any = when (type) {
        "string" -> v.toString().also { require(it.length <= 255) { "$key: 255 characters at most" } }
        "text" -> v.toString().also { require(it.length <= 10_000) { "$key: 10,000 characters at most" } }
        "number" -> (if (v is Number) v.toDouble() else v.toString().trim().replace(',', '.').toDoubleOrNull())
            ?.takeIf { it.isFinite() } ?: throw IllegalArgumentException("$key: a number is expected")
        "integer" -> (if (v is Number) v.toLong() else v.toString().trim().toLongOrNull()) ?: throw IllegalArgumentException("$key: an integer is expected")
        "boolean" -> when (v) {
            is Boolean -> v
            else -> when (v.toString().trim().lowercase()) { "true", "1" -> true; "false", "0" -> false; else -> throw IllegalArgumentException("$key: true or false") }
        }
        else -> throw IllegalArgumentException("$key: unknown type $type")
    }

    /** [values] reduced to the declared settings, converted; null or empty: the default. */
    fun clean(manifest: PluginManifest, values: Map<String, Any?>): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for ((k, v) in values) {
            val s = manifest.settings.firstOrNull { it.key == k } ?: throw IllegalArgumentException("Unknown setting \"$k\"")
            if (v == null || (v is String && v.isBlank())) continue
            out[k] = convert(s.type, v, k)
        }
        return out
    }
}
