package ax.ibr.thermobox.pluginengine

import ax.ibr.thermobox.business.plugins.PluginEngine
import ax.ibr.thermobox.business.plugins.PluginPackage
import ax.ibr.thermobox.business.plugins.PluginRuntime
import ax.ibr.thermobox.business.plugins.PluginServices
import org.graalvm.polyglot.Engine

/**
 * GraalJS, for the server plugins. One [Engine] for all of them: each plugin has its own context
 * (nothing shared between two plugins but the parsed code), and the memory of the engine is only
 * paid once, at the first plugin started.
 */
class GraalPluginEngine : PluginEngine {

    private val engineHolder = lazy {
        // The compiler of GraalVM is never there on an ordinary JVM: not worth a warning at each start
        if (System.getProperty(ATTACH_WARNING) == null) System.setProperty(ATTACH_WARNING, "ignore")
        Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build()
    }

    override val api: Int get() = SERVER_API

    override val description: String
        get() = "GraalJS " + (engineHolder.value.languages["js"]?.version ?: "?")

    override fun create(pkg: PluginPackage, services: PluginServices): PluginRuntime = GraalPluginRuntime(engineHolder.value, pkg, services)

    override fun close() {
        if (engineHolder.isInitialized()) engineHolder.value.close(true)
    }

    private companion object {
        /** The same as server-api in thermobox-plugin-engine.properties. */
        const val SERVER_API = 1
        const val ATTACH_WARNING = "polyglotimpl.AttachLibraryFailureAction"
    }
}
