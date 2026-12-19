package ax.ibr.thermobox.business.update

import ax.ibr.thermobox.common.update.Version
import java.util.Properties

/** Version this build was made from (thermobox-version.properties, filled in by Maven). */
object BuildInfo {

    /** The repository of ThermoBox, the one this project publishes. */
    const val OFFICIAL_SOURCE = "https://github.com/IbraxTheKing/ThermoBox"

    private val props: Properties by lazy {
        Properties().apply { BuildInfo::class.java.getResourceAsStream("/thermobox-version.properties")?.use { load(it) } }
    }

    /** A property, null when Maven did not fill it in. */
    private fun read(key: String): String? =
        props.getProperty(key)?.trim()?.takeUnless { it.isEmpty() || it.startsWith("\${") }

    /** Tag of the release, or "dev" for a build without -Dthermobox.version. */
    val text: String by lazy { read("version") ?: "dev" }

    val version: Version? by lazy { Version.parse(text) }

    /** Repository this build was made from (-Dthermobox.source), the official one by default. */
    val source: String by lazy { read("source")?.trimEnd('/') ?: OFFICIAL_SOURCE }

    /** Commit this build was made from (-Dthermobox.commit), null when unknown (local build). */
    val commit: String? by lazy { read("commit")?.takeIf { Regex("[0-9a-fA-F]{7,40}").matches(it) }?.lowercase() }
}
