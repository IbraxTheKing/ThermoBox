package ax.ibr.thermobox.persistence.plugins

import ax.ibr.thermobox.persistence.jdbc.JdbcDatabase
import ax.ibr.thermobox.persistence.jdbc.execute
import ax.ibr.thermobox.persistence.jdbc.insert
import ax.ibr.thermobox.persistence.jdbc.query
import java.security.MessageDigest
import java.sql.ResultSet
import java.time.LocalDateTime

/** Type of a column of a plugin table. */
enum class PluginColumnType(val sql: String, val indexable: Boolean) {
    /** Up to 255 characters, may be indexed. */
    STRING("VARCHAR(255)", true),
    /** Up to 64 KB, not indexed. */
    TEXT("TEXT", false),
    INTEGER("BIGINT", true),
    NUMBER("DOUBLE", true),
    BOOLEAN("BOOLEAN", true),
    DATETIME("DATETIME(3)", true);

    companion object {
        fun of(name: String): PluginColumnType = entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: throw IllegalArgumentException("Unknown column type \"$name\": string, text, integer, number, boolean or datetime")
    }
}

data class PluginColumn(val name: String, val type: PluginColumnType)

/** A table a plugin declares in its plugin.json: its columns and the indexes it needs. */
data class PluginTable(val name: String, val columns: List<PluginColumn>, val indexes: List<List<String>> = emptyList()) {
    fun column(name: String): PluginColumn? = columns.firstOrNull { it.name == name }
}

/** A condition of a query: a column, an operator, a value (a list for `in`). */
data class PluginCondition(val column: String, val op: String, val value: Any?)

/**
 * The tables of one server plugin, and only them: a plugin never writes SQL. The server builds
 * every statement from the tables the plugin declared (its plugin.json), with their column names
 * as the only identifiers and the values always as parameters: a plugin cannot reach, change or
 * delete anything else of the database.
 *
 * Each table is named `plg_<plugin>_<hash>_<table>`: the id of the plugin made safe and short,
 * then the first 8 hexadecimal characters of the SHA-256 of its id (two plugins never share a
 * table, even with ids that read the same once shortened). Every table has `id` (primary key),
 * `created_at` and `updated_at`, filled in by the server.
 *
 * A new version of a plugin may add tables, columns and indexes: they are added. Columns and tables
 * it no longer declares are kept (their data with them), until the plugin is removed with its data.
 */
class PluginTables(private val db: JdbcDatabase, val pluginId: String, tables: List<PluginTable>) {

    private val tables: Map<String, PluginTable> = tables.associateBy { it.name }

    init {
        require(tables.size <= MAX_TABLES) { "$MAX_TABLES tables at most" }
        for (t in tables) {
            require(NAME.matches(t.name)) { "Invalid table name \"${t.name}\": lowercase letters, digits and _, 24 characters at most" }
            require(t.columns.isNotEmpty() && t.columns.size <= MAX_COLUMNS) { "Table ${t.name}: 1 to $MAX_COLUMNS columns" }
            for (c in t.columns) {
                require(NAME.matches(c.name) && c.name !in RESERVED) { "Table ${t.name}: invalid column name \"${c.name}\"" }
            }
            require(t.columns.map { it.name }.toSet().size == t.columns.size) { "Table ${t.name}: a column is declared twice" }
            for (index in t.indexes) {
                require(index.isNotEmpty() && index.size <= 4) { "Table ${t.name}: an index has 1 to 4 columns" }
                for (name in index) {
                    val c = t.column(name) ?: if (name in RESERVED) null else throw IllegalArgumentException("Table ${t.name}: index on unknown column $name")
                    require(c == null || c.type.indexable) { "Table ${t.name}: a text column cannot be indexed (use string)" }
                }
            }
        }
    }

    /** The name of [table] in the database. */
    fun physical(table: String): String = "${prefix(pluginId)}${table}"

    private fun table(name: String): PluginTable = tables[name] ?: throw IllegalArgumentException("Unknown table \"$name\" (declare it in plugin.json)")

    /** Creates the declared tables, columns and indexes that do not exist yet. */
    fun ensure() {
        db.read { cx ->
            for (t in tables.values) {
                val name = physical(t.name)
                val columns = t.columns.joinToString("") { ",\n  `${it.name}` ${it.type.sql} NULL" }
                cx.execute(
                    "CREATE TABLE IF NOT EXISTS `$name` (\n  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,\n" +
                        "  created_at DATETIME(3) NOT NULL,\n  updated_at DATETIME(3) NOT NULL$columns\n) DEFAULT CHARSET=utf8mb4",
                )
                val existing = cx.query(
                    "SELECT COLUMN_NAME AS c FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?", name,
                ) { it.getString("c").lowercase() }.toSet()
                for (c in t.columns) if (c.name !in existing) cx.execute("ALTER TABLE `$name` ADD COLUMN `${c.name}` ${c.type.sql} NULL")
                val indexes = cx.query(
                    "SELECT DISTINCT INDEX_NAME AS i FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?", name,
                ) { it.getString("i").lowercase() }.toSet()
                for (index in t.indexes) {
                    val indexName = "ix_" + hash(index.joinToString(",")).take(12)
                    if (indexName !in indexes) cx.execute("CREATE INDEX `$indexName` ON `$name` (${index.joinToString(", ") { "`$it`" }})")
                }
            }
        }
    }

    /** Adds a row; answers its id. */
    fun insert(table: String, values: Map<String, Any?>): Long {
        val t = table(table)
        val row = clean(t, values)
        val now = utcNow()
        val names = listOf("created_at", "updated_at") + row.keys
        val params = listOf<Any?>(now, now) + row.values
        return db.read { cx ->
            cx.insert("INSERT INTO `${physical(t.name)}` (${names.joinToString(", ") { "`$it`" }}) VALUES (${names.joinToString(", ") { "?" }})", *params.toTypedArray())
        }
    }

    /** Changes the given columns of the rows that match [where]; answers how many. */
    fun update(table: String, where: List<PluginCondition>, values: Map<String, Any?>): Int {
        val t = table(table)
        val row = clean(t, values)
        if (row.isEmpty()) return 0
        val (sql, params) = whereSql(t, where)
        val set = (row.keys.map { "`$it` = ?" } + "updated_at = ?").joinToString(", ")
        return db.read { cx ->
            cx.execute("UPDATE `${physical(t.name)}` SET $set$sql LIMIT $MAX_ROWS", *(row.values.toList() + utcNow() + params).toTypedArray())
        }
    }

    /** Removes the rows that match [where] (all of them when it is empty: the plugin asked for it). */
    fun delete(table: String, where: List<PluginCondition>): Int {
        val t = table(table)
        val (sql, params) = whereSql(t, where)
        return db.read { cx -> cx.execute("DELETE FROM `${physical(t.name)}`$sql", *params.toTypedArray()) }
    }

    /** The rows that match [where], sorted by [orderBy] (`-` in front: descending), [limit] at most. */
    fun find(table: String, where: List<PluginCondition>, orderBy: List<String> = listOf("id"), limit: Int = 100, offset: Int = 0): List<Map<String, Any?>> {
        val t = table(table)
        val (sql, params) = whereSql(t, where)
        val order = orderBy.ifEmpty { listOf("id") }.joinToString(", ") { o ->
            val desc = o.startsWith("-")
            val name = o.removePrefix("-")
            require(name in RESERVED || t.column(name) != null) { "Unknown column \"$name\" in orderBy" }
            "`$name`" + if (desc) " DESC" else ""
        }
        val n = limit.coerceIn(1, MAX_ROWS)
        val from = offset.coerceIn(0, 1_000_000)
        return db.read { cx ->
            cx.query("SELECT * FROM `${physical(t.name)}`$sql ORDER BY $order LIMIT $n OFFSET $from", *params.toTypedArray()) { rs -> row(t, rs) }
        }
    }

    fun count(table: String, where: List<PluginCondition>): Long {
        val t = table(table)
        val (sql, params) = whereSql(t, where)
        return db.read { cx -> cx.query("SELECT COUNT(*) AS n FROM `${physical(t.name)}`$sql", *params.toTypedArray()) { it.getLong("n") }.first() }
    }

    /** Removes every table of the plugin, declared now or before (the plugin is removed with its data). */
    fun dropAll() {
        db.read { cx ->
            val names = cx.query(
                "SELECT TABLE_NAME AS t FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME LIKE ?",
                prefix(pluginId).replace("_", "\\_") + "%",
            ) { it.getString("t") }
            for (n in names) if (n.startsWith(prefix(pluginId))) cx.execute("DROP TABLE IF EXISTS `$n`")
        }
    }

    /** The values of a row, converted to the types of their columns; unknown columns refused. */
    private fun clean(t: PluginTable, values: Map<String, Any?>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((name, v) in values) {
            if (name in RESERVED) continue
            val c = t.column(name) ?: throw IllegalArgumentException("Table ${t.name} has no column \"$name\"")
            out[name] = convert(c, v)
        }
        return out
    }

    private fun whereSql(t: PluginTable, conditions: List<PluginCondition>): Pair<String, List<Any?>> {
        require(conditions.size <= 20) { "20 conditions at most" }
        if (conditions.isEmpty()) return "" to emptyList()
        val params = ArrayList<Any?>()
        val parts = conditions.map { w ->
            val column = if (w.column in RESERVED) PluginColumn(w.column, if (w.column == "id") PluginColumnType.INTEGER else PluginColumnType.DATETIME)
            else t.column(w.column) ?: throw IllegalArgumentException("Table ${t.name} has no column \"${w.column}\"")
            val name = "`${column.name}`"
            when (w.op) {
                "eq", "ne" -> if (w.value == null) "$name IS ${if (w.op == "ne") "NOT " else ""}NULL" else {
                    params += convert(column, w.value)
                    "$name ${if (w.op == "ne") "<>" else "="} ?"
                }
                "lt", "lte", "gt", "gte" -> {
                    params += convert(column, w.value ?: throw IllegalArgumentException("${w.op}: a value is needed"))
                    "$name ${mapOf("lt" to "<", "lte" to "<=", "gt" to ">", "gte" to ">=")[w.op]} ?"
                }
                "in" -> {
                    val list = (w.value as? Collection<*>)?.toList() ?: throw IllegalArgumentException("in: a list is needed")
                    require(list.size in 1..500) { "in: 1 to 500 values" }
                    list.forEach { params += convert(column, it) }
                    "$name IN (${list.joinToString(", ") { "?" }})"
                }
                "like" -> {
                    require(column.type == PluginColumnType.STRING || column.type == PluginColumnType.TEXT) { "like: on a string or text column" }
                    // The plugin's text is searched as it is: % and _ are characters, not jokers
                    val text = w.value?.toString() ?: ""
                    params += "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
                    "$name LIKE ?"
                }
                else -> throw IllegalArgumentException("Unknown operator \"${w.op}\": eq, ne, lt, lte, gt, gte, in, like")
            }
        }
        return " WHERE " + parts.joinToString(" AND ") to params
    }

    private fun convert(c: PluginColumn, v: Any?): Any? {
        if (v == null) return null
        return when (c.type) {
            PluginColumnType.STRING -> v.toString().also { require(it.length <= 255) { "${c.name}: 255 characters at most" } }
            PluginColumnType.TEXT -> v.toString().also { require(it.length <= 60_000) { "${c.name}: 60,000 characters at most" } }
            PluginColumnType.INTEGER -> when (v) {
                is Number -> v.toLong()
                else -> v.toString().toLongOrNull() ?: throw IllegalArgumentException("${c.name}: an integer is expected")
            }
            PluginColumnType.NUMBER -> when (v) {
                is Number -> v.toDouble().also { require(it.isFinite()) { "${c.name}: a finite number is expected" } }
                else -> v.toString().toDoubleOrNull()?.takeIf { it.isFinite() } ?: throw IllegalArgumentException("${c.name}: a number is expected")
            }
            PluginColumnType.BOOLEAN -> when (v) {
                is Boolean -> v
                else -> when (v.toString().lowercase()) { "true", "1" -> true; "false", "0" -> false; else -> throw IllegalArgumentException("${c.name}: true or false is expected") }
            }
            PluginColumnType.DATETIME -> when (v) {
                is LocalDateTime -> v
                else -> parseDate(v.toString()) ?: throw IllegalArgumentException("${c.name}: a date is expected (ISO 8601, 2026-12-19T20:00:00)")
            }
        }
    }

    private fun row(t: PluginTable, rs: ResultSet): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        out["id"] = rs.getLong("id")
        out["created_at"] = utc(rs, "created_at")
        out["updated_at"] = utc(rs, "updated_at")
        for (c in t.columns) {
            out[c.name] = when (c.type) {
                PluginColumnType.STRING, PluginColumnType.TEXT -> rs.getString(c.name)
                PluginColumnType.INTEGER -> rs.getLong(c.name).takeUnless { rs.wasNull() }
                PluginColumnType.NUMBER -> rs.getDouble(c.name).takeUnless { rs.wasNull() }
                PluginColumnType.BOOLEAN -> rs.getBoolean(c.name).takeUnless { rs.wasNull() }
                PluginColumnType.DATETIME -> utc(rs, c.name)
            }
        }
        return out
    }

    /** A datetime column as ISO 8601 in UTC (2026-12-19T20:00:00Z). */
    private fun utc(rs: ResultSet, column: String): String? =
        rs.getTimestamp(column)?.toLocalDateTime()?.let { java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(it.withNano(it.nano / 1_000_000 * 1_000_000)) + "Z" }

    companion object {
        const val MAX_TABLES = 10
        const val MAX_COLUMNS = 40
        const val MAX_ROWS = 1000
        private val NAME = Regex("[a-z][a-z0-9_]{0,23}")
        private val RESERVED = setOf("id", "created_at", "updated_at")

        /** `plg_<plugin>_<hash>_`: what every table of [pluginId] starts with. */
        fun prefix(pluginId: String): String {
            val slug = pluginId.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').takeLast(20).trim('_')
            return "plg_${slug}_${hash(pluginId).take(8)}_"
        }

        private fun hash(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun utcNow(): LocalDateTime = LocalDateTime.now(java.time.ZoneOffset.UTC).withNano(0)

        /**
         * The dates of the plugins are kept in UTC: 2026-12-19T20:00:00Z, with an offset
         * (+01:00, converted), or without (2026-12-19T20:00, 2026-12-19 20:00:00: taken as UTC).
         */
        fun parseDate(text: String): LocalDateTime? {
            val t = text.trim()
            runCatching { return LocalDateTime.parse(t.replace(' ', 'T')) }
            runCatching { return java.time.OffsetDateTime.parse(t).withOffsetSameInstant(java.time.ZoneOffset.UTC).toLocalDateTime() }
            runCatching { return java.time.Instant.parse(t).atOffset(java.time.ZoneOffset.UTC).toLocalDateTime() }
            return null
        }
    }
}
