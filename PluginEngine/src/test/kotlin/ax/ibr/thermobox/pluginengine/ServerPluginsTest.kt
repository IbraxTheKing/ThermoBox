package ax.ibr.thermobox.pluginengine

import ax.ibr.thermobox.business.plugins.EngineRange
import ax.ibr.thermobox.business.plugins.PluginCaller
import ax.ibr.thermobox.business.plugins.PluginData
import ax.ibr.thermobox.business.plugins.PluginEngine
import ax.ibr.thermobox.business.plugins.PluginEngineFile
import ax.ibr.thermobox.business.plugins.PluginEngineInfo
import ax.ibr.thermobox.business.plugins.PluginEngineManager
import ax.ibr.thermobox.business.plugins.PluginHttp
import ax.ibr.thermobox.business.plugins.PluginManifest
import ax.ibr.thermobox.business.plugins.PluginPackage
import ax.ibr.thermobox.business.plugins.PluginPermission
import ax.ibr.thermobox.business.plugins.PluginTask
import ax.ibr.thermobox.business.plugins.ServerPlugins
import ax.ibr.thermobox.common.access.AccessScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ServerPluginsTest {

    private fun zip(files: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((k, v) in files) {
                z.putNextEntry(ZipEntry(k))
                z.write(v.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun manifest(extra: String = "") = """
        { "id": "ax.ibr.test", "name": "Test", "version": "1.0.0", "engine": "27.1", "main": "server.js",
          "permissions": ["rooms.read", "routes", "tasks"$extra],
          "settings": [{ "key": "greeting", "label": "Greeting", "type": "string", "default": "Bonjour" },
                       { "key": "token", "label": "Token", "type": "string", "secret": true }] }
    """.trimIndent()

    private val engine: PluginEngine = GraalPluginEngine()

    private val data = object : PluginData {
        override fun rooms(scope: AccessScope?) = listOf(1L, 2L, 3L).filter { scope == null || scope.canSee(it) }
            .map { mapOf("id" to it, "name" to "Salle $it", "kind" to "room", "parent" to null, "children" to emptyList<Long>()) }
        override fun current(id: Long, scope: AccessScope?) = null
        override fun history(id: Long, from: Instant, to: Instant, scope: AccessScope?) = null
    }

    @Test
    fun `plugin json is checked`() {
        val ok = PluginManifest.parse(manifest().toByteArray())
        assertEquals("ax.ibr.test", ok.id)
        assertTrue(ok.has(PluginPermission.ROUTES))
        assertThrows<IllegalArgumentException> { PluginManifest.parse("""{"id":"Bad Id","name":"x","version":"1.0"}""".toByteArray()) }
        assertThrows<IllegalArgumentException> { PluginManifest.parse("""{"id":"a.b","name":"x","version":"1.0","permissions":["root"]}""".toByteArray()) }
        // Sites without the permission, the permission without sites, an address instead of a name
        assertThrows<IllegalArgumentException> { PluginManifest.parse("""{"id":"a.b","name":"x","version":"1.0","network":["example.org"]}""".toByteArray()) }
        assertThrows<IllegalArgumentException> { PluginManifest.parse("""{"id":"a.b","name":"x","version":"1.0","permissions":["network"]}""".toByteArray()) }
        assertThrows<IllegalArgumentException> { PluginManifest.parse("""{"id":"a.b","name":"x","version":"1.0","permissions":["network"],"network":["10.0.0.1"]}""".toByteArray()) }
        // Tables need the storage permission
        assertThrows<IllegalArgumentException> { PluginManifest.parse("""{"id":"a.b","name":"x","version":"1.0","tables":{"t":{"columns":{"a":"string"}}}}""".toByteArray()) }
        val weather = PluginManifest.parse("""{"id":"a.b","name":"x","version":"1.0","permissions":["network"],"network":["api.open-meteo.com","*.example.org"]}""".toByteArray())
        assertTrue(weather.allowsHost("api.open-meteo.com"))
        assertTrue(weather.allowsHost("a.example.org"))
        assertFalse(weather.allowsHost("example.org.evil.com"))
        assertFalse(weather.allowsHost("evilexample.org"))
        assertFalse(weather.allowsHost("open-meteo.com"))
    }

    @Test
    fun `an archive cannot hold paths outside of it`() {
        assertThrows<IllegalArgumentException> { PluginPackage.read(zip(mapOf("plugin.json" to manifest(), "server.js" to "", "../evil.js" to ""))) }
        assertThrows<IllegalArgumentException> { PluginPackage.read(zip(mapOf("plugin.json" to manifest()))) }
        assertThrows<IllegalArgumentException> { PluginPackage.read("not a zip".toByteArray()) }
        // A folder zipped: plugin.json one level down is found
        val p = PluginPackage.read(zip(mapOf("test/plugin.json" to manifest(), "test/server.js" to "")))
        assertEquals("ax.ibr.test", p.manifest.id)
    }

    @Test
    fun `only the approved sites, in HTTPS, are reached`() {
        val http = PluginHttp("a.b", { listOf("api.open-meteo.com") })
        assertThrows<IllegalArgumentException> { http.check("http://api.open-meteo.com/v1/forecast") }
        assertThrows<IllegalArgumentException> { http.check("https://example.org/") }
        assertThrows<IllegalArgumentException> { http.check("https://127.0.0.1/") }
        assertThrows<IllegalArgumentException> { http.check("https://api.open-meteo.com:8443/") }
    }

    @Test
    fun `a plugin is installed only once approved, then answers its routes`(@TempDir dir: Path) {
        val code = """
            const greeting = thermobox.settings.get('greeting');
            let runs = 0;
            thermobox.tasks.every(60, 'count', () => { runs++; });
            thermobox.routes.get('/hello/:name', (req) => ({ text: greeting + ' ' + req.params.name, user: req.user.username }));
            thermobox.routes.get('/rooms', () => thermobox.rooms.list().map((r) => r.id));
            thermobox.routes.get('/missing', () => thermobox.reply(404, { error: 'none' }));
            thermobox.routes.get('/runs', () => runs);
            thermobox.routes.get('/java', () => typeof Java + ' ' + typeof Polyglot + ' ' + typeof load);
            thermobox.routes.get('/loop', () => { let x = 0; for (;;) { x++; } });
            thermobox.routes.get('/climate', () => thermobox.climate.current(1));
            thermobox.routes.get('/net', () => thermobox.http.get('https://example.org/'));
        """.trimIndent()
        val plugins = ServerPlugins(dir, { throw IllegalStateException("no lock in this test") }, { _, _ -> throw IllegalStateException("no table") }, data, { engine }, enabled = true)
        val sent = plugins.upload(zip(mapOf("plugin.json" to manifest(), "server.js" to code)))
        assertFalse(sent.running)
        assertNotNull(sent.pending)
        assertEquals(setOf("rooms.read", "routes", "tasks"), sent.pending!!.newPermissions)
        val user = PluginCaller(7, "alice", "VIEWER", AccessScope(false, setOf(1L, 3L), emptySet()))
        assertNull(plugins.answer("ax.ibr.test", "GET", "/hello/x", emptyMap(), null, user))

        assertThrows<IllegalArgumentException> { plugins.approve("ax.ibr.test", "not-the-archive", true, "admin") }
        val approved = plugins.approve("ax.ibr.test", sent.pending!!.sha256, true, "admin")
        assertTrue(approved.running, approved.error ?: "")
        assertEquals(listOf(PluginTask("count", 60)), approved.tasks)
        try {
            fun get(path: String) = plugins.answer("ax.ibr.test", "GET", path, emptyMap(), null, user)!!
            assertEquals("""{"text":"Bonjour Marie","user":"alice"}""", get("/hello/Marie").body)
            // Only what the user may see
            assertEquals("[1,3]", get("/rooms").body)
            assertEquals(404, get("/missing").status)
            assertEquals(404, get("/nowhere").status)
            assertEquals("\"undefined undefined undefined\"", get("/java").body)
            // Not asked, not approved: refused
            assertTrue(get("/climate").body.contains("climate.read"), get("/climate").body)
            assertTrue(get("/net").body.contains("network"), get("/net").body)
            // An endless loop is stopped, and the plugin answers again after (started again)
            assertEquals(500, get("/loop").status)
            assertEquals("0", get("/runs").body)

            plugins.setSettings("ax.ibr.test", mapOf("greeting" to "Salut", "token" to "s3cret"))
            assertEquals("""{"text":"Salut Marie","user":"alice"}""", get("/hello/Marie").body)
            assertEquals("s3cret", plugins.list().single().state!!.settings["token"])

            // Nothing runs that was not approved: an archive changed on the disk
            Files.write(dir.resolve("ax.ibr.test/package.tbsplugin"), zip(mapOf("plugin.json" to manifest(), "server.js" to "/* other */")))
            val changed = plugins.setEnabled("ax.ibr.test", true)
            assertFalse(changed.running)
            assertTrue(changed.error!!.contains("approved"), changed.error)
        } finally {
            plugins.stop()
        }
    }

    @Test
    fun `a new version asking more is not run before it is approved`(@TempDir dir: Path) {
        val plugins = ServerPlugins(dir, { throw IllegalStateException() }, { _, _ -> throw IllegalStateException() }, data, { engine }, enabled = true)
        try {
            val v1 = plugins.upload(zip(mapOf("plugin.json" to manifest(), "server.js" to "thermobox.routes.get('/v', () => 1);")))
            plugins.approve("ax.ibr.test", v1.pending!!.sha256, true, "admin")
            val v2 = plugins.upload(
                zip(mapOf("plugin.json" to manifest(""", "network"""").replace("\"settings\"", "\"network\": [\"api.example.org\"], \"settings\""), "server.js" to "thermobox.routes.get('/v', () => 2);")),
            )
            assertEquals(setOf("network"), v2.pending!!.newPermissions)
            assertEquals(listOf("api.example.org"), v2.pending!!.newNetwork)
            val user = PluginCaller(1, "admin", "ADMIN", AccessScope(true, emptySet(), emptySet()))
            assertEquals("1", plugins.answer("ax.ibr.test", "GET", "/v", emptyMap(), null, user)!!.body)
            plugins.approve("ax.ibr.test", v2.pending!!.sha256, true, "admin")
            assertEquals("2", plugins.answer("ax.ibr.test", "GET", "/v", emptyMap(), null, user)!!.body)
            plugins.remove("ax.ibr.test", data = false)
            assertTrue(plugins.list().isEmpty())
        } finally {
            plugins.stop()
        }
    }

    @Test
    fun `the engine works, and says what it needs`() {
        val info = PluginEngineFile.info(GraalPluginEngine::class.java.getResourceAsStream("/thermobox-plugin-engine.properties")!!)!!
        assertEquals(info.serverApi, engine.api)
        assertTrue(engine.api <= PluginEngine.API)
        assertTrue(ServerPlugins.selfTest(engine).startsWith("GraalJS"))
    }

    @Test
    fun `a plugin says the engines it works with`() {
        fun range(json: String) = PluginManifest.parse("""{"id":"a.b","name":"x","version":"1.0","engine":$json}""".toByteArray()).engine
        assertEquals(EngineRange("27.1"), range("\"27.1\""))
        assertEquals(EngineRange("27.1", "27.6"), range("""{"min":"27.1","max":"27.6"}"""))
        assertNull(range("null"))
        for (bad in listOf("27", "\"v27\"", "{}", """{"max":"27.6"}""", """{"min":"27.6","max":"27.1"}""")) assertThrows<IllegalArgumentException>(bad) { range(bad) }

        val e = PluginEngineInfo("27.6.2", pluginsFrom = "27.1")
        assertNull(e.refuses(EngineRange("27.1")))
        assertNull(e.refuses(EngineRange("27.6")))
        assertNull(e.refuses(EngineRange("27.1", "27.6")))
        assertNull(e.refuses(null))
        assertNotNull(e.refuses(EngineRange("27.10")))
        assertNotNull(e.refuses(EngineRange("27.6.3")))
        assertNotNull(e.refuses(EngineRange("27.1", "27.5")))
        // An engine that gave up on old plugins still runs the one whose author tried it
        val later = PluginEngineInfo("28.1.0", pluginsFrom = "27.10")
        assertNotNull(later.refuses(EngineRange("27.1")))
        assertNull(later.refuses(EngineRange("27.1", "28.1")))
        assertNull(PluginEngineInfo("dev").refuses(EngineRange("99.1")))
        assertNotNull(PluginEngineInfo("28.1", serverApi = PluginEngine.API + 1).refusesServer())
        assertNull(PluginEngineInfo("28.1", serverApi = PluginEngine.API).refusesServer())
    }

    @Test
    fun `an engine that would stop a plugin in use is refused`(@TempDir dir: Path) {
        var info = PluginEngineInfo("27.1.0", pluginsFrom = "27.1")
        val plugins = ServerPlugins(dir, { throw IllegalStateException() }, { _, _ -> throw IllegalStateException() }, data, { engine }, enabled = true, engineInfo = { info })
        fun archive(range: String) = zip(mapOf("plugin.json" to manifest().replace("\"engine\": \"27.1\"", "\"engine\": $range"), "server.js" to "thermobox.routes.get('/v', () => 1);"))
        try {
            // Not said, or for another engine: not installed
            assertThrows<IllegalArgumentException> { plugins.upload(archive("null")) }
            val later = plugins.upload(archive("\"27.2\""))
            assertTrue(later.pending!!.warnings.any { it.contains("27.2") }, later.pending!!.warnings.toString())
            assertThrows<IllegalArgumentException> { plugins.approve("ax.ibr.test", later.pending!!.sha256, true, "admin") }

            val ok = plugins.upload(archive("""{"min":"27.1","max":"27.2"}"""))
            assertTrue(plugins.approve("ax.ibr.test", ok.pending!!.sha256, true, "admin").running)
            assertTrue(plugins.blockers(PluginEngineInfo("27.2.4")).isEmpty())
            assertEquals(listOf("ax.ibr.test"), plugins.blockers(PluginEngineInfo("27.3.0")).map { it.id })
            assertEquals(setOf("ax.ibr.test"), plugins.runningIds())

            // Turned off, it holds nothing back
            plugins.setEnabled("ax.ibr.test", false)
            assertTrue(plugins.blockers(PluginEngineInfo("27.3.0")).isEmpty())

            // It does not start in an engine it is not made for
            info = PluginEngineInfo("27.3.0")
            val r = plugins.setEnabled("ax.ibr.test", true)
            assertFalse(r.running)
            assertTrue(r.error!!.contains("27.2"), r.error)
        } finally {
            plugins.stop()
        }
    }

    /**
     * The promise made to the plugins: `contract/<version>/server.js` uses all an engine of that
     * version offered and says what it got. These files are **never changed**: an engine that
     * fails here breaks the plugins of that version. A new function goes in a new folder.
     */
    @Test
    fun `the plugins of the earlier engines still work`(@TempDir dir: Path) {
        for (version in listOf("27.1")) {
            fun file(name: String) = String(javaClass.getResourceAsStream("/contract/$version/$name")!!.readAllBytes(), Charsets.UTF_8)
            val rich = object : PluginData {
                override fun rooms(scope: AccessScope?) = listOf(mapOf("id" to 3L, "name" to "Salle 3", "kind" to "room", "parent" to null, "children" to emptyList<Long>()))
                override fun current(id: Long, scope: AccessScope?) = mapOf("id" to id, "average" to 20.5, "setpoint" to 21.0, "setpointFrom" to 1L)
                override fun history(id: Long, from: Instant, to: Instant, scope: AccessScope?) = listOf(mapOf("date" to from.toString(), "value" to 19.5))
            }
            val plugins = ServerPlugins(dir.resolve(version), { throw IllegalStateException() }, { _, _ -> throw IllegalStateException() }, rich, { engine }, enabled = true)
            try {
                val sent = plugins.upload(zip(mapOf("plugin.json" to file("plugin.json"), "server.js" to file("server.js"))))
                val r = plugins.approve("ax.ibr.contract", sent.pending!!.sha256, true, "admin")
                assertTrue(r.running, r.error ?: "")
                assertEquals(listOf(PluginTask("named", 5), PluginTask("task2", 60)), r.tasks)
                val user = PluginCaller(7, "alice", "VIEWER", AccessScope(true, emptySet(), emptySet()))
                for (method in listOf("GET", "POST", "PUT", "DELETE")) {
                    val reply = plugins.answer("ax.ibr.contract", method, "/echo/a%20b", mapOf("q" to "1"), if (method == "GET") null else """{"x":1}""", user)!!
                    assertEquals(200, reply.status, reply.body)
                    assertEquals("""{"method":"$method","path":"/echo/a%20b","name":"a b","q":"1","body":${if (method == "GET") "null" else """{"x":1}"""},"user":{"id":7,"username":"alice","role":"VIEWER"}}""", reply.body)
                }
                val checks = plugins.answer("ax.ibr.contract", "GET", "/checks", emptyMap(), null, user)!!
                assertEquals("[]", checks.body, "Broken for the plugins of $version")
                assertEquals(418, plugins.answer("ax.ibr.contract", "GET", "/teapot", emptyMap(), null, user)!!.status)
            } finally {
                plugins.stop()
            }
        }
    }

    @Test
    fun `without the engine no plugin is installed nor runs, what was installed waits for it`(@TempDir dir: Path) {
        var present: PluginEngine? = engine
        val plugins = ServerPlugins(dir, { throw IllegalStateException() }, { _, _ -> throw IllegalStateException() }, data, { present }, enabled = true)
        val user = PluginCaller(1, "admin", "ADMIN", AccessScope(true, emptySet(), emptySet()))
        val archive = zip(mapOf("plugin.json" to manifest(), "server.js" to "thermobox.routes.get('/v', () => 1);"))
        try {
            plugins.approve("ax.ibr.test", plugins.upload(archive).pending!!.sha256, true, "admin")
            assertTrue(plugins.active)

            plugins.haltAll()
            present = null
            assertFalse(plugins.active)
            assertThrows<IllegalStateException> { plugins.upload(archive) }
            assertNull(plugins.answer("ax.ibr.test", "GET", "/v", emptyMap(), null, user))
            assertTrue(plugins.list().single().state!!.enabled)

            present = engine
            plugins.start()
            assertEquals("1", plugins.answer("ax.ibr.test", "GET", "/v", emptyMap(), null, user)!!.body)
        } finally {
            plugins.stop()
        }
    }

    @Test
    fun `a file that is not an engine is refused and nothing is installed`(@TempDir dir: Path) {
        Files.write(dir.resolve(PluginEngineManager.FILE), zip(mapOf("hello.txt" to "x")))
        val manager = PluginEngineManager(dir, { ax.ibr.thermobox.business.update.UpdateConfig() }, { true }, "dev", onReady = {}, onStop = {})
        manager.install("admin")
        val end = System.currentTimeMillis() + 10_000
        while (manager.status().installing && System.currentTimeMillis() < end) Thread.sleep(20)
        assertFalse(manager.status().installed)
        assertTrue(manager.status().error!!.contains("not a ThermoBox plugin engine"), manager.status().error)
        assertNull(manager.engine)

        val forbidden = PluginEngineManager(dir, { ax.ibr.thermobox.business.update.UpdateConfig() }, { false }, "dev", onReady = {}, onStop = {})
        assertThrows<IllegalStateException> { forbidden.install("admin") }
    }
}
