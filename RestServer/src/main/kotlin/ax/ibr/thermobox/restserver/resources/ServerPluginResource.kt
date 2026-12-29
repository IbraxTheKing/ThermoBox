package ax.ibr.thermobox.restserver.resources

import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.business.plugins.PendingPlugin
import ax.ibr.thermobox.business.plugins.PluginCaller
import ax.ibr.thermobox.business.plugins.PluginLogLine
import ax.ibr.thermobox.business.plugins.PluginManifest
import ax.ibr.thermobox.business.plugins.PluginPermission
import ax.ibr.thermobox.business.plugins.ServerPluginInfo
import ax.ibr.thermobox.persistence.plugins.PluginTables
import ax.ibr.thermobox.restserver.audit.Audited
import ax.ibr.thermobox.restserver.security.currentUser
import ax.ibr.thermobox.restserver.security.scope
import ax.ibr.utils.rest.RequiresRole
import jakarta.ws.rs.Consumes
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.PUT
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.Produces
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.core.SecurityContext
import jakarta.ws.rs.core.UriInfo

/**
 * Server plugins (Serveur › Plugins serveur), for the administrators: send an archive, see what it
 * asks (permissions, sites, tables), approve it, set it, start or stop it, read its log, remove it.
 * Any user: the client parts of the plugins running, for the clients that accept them.
 */
@Path("api/v2/server-plugins")
@Produces(MediaType.APPLICATION_JSON)
class ServerPluginResource {

    private val plugins = BusinessFactory.getServerPlugins()

    @Context
    private lateinit var security: SecurityContext

    @GET
    @RequiresRole("ADMIN")
    fun list(): ServerPluginsDto = ServerPluginsDto(plugins.active, plugins.list().map { ServerPluginDto.of(it) })

    /** The body is the archive (.tbsplugin), 5 MB at most; it waits for approval. */
    @POST
    @Consumes(MediaType.WILDCARD)
    @RequiresRole("ADMIN")
    @Audited("plugin.upload", target = "plugin", body = false)
    fun upload(data: ByteArray?): Response = handle {
        ServerPluginDto.of(plugins.upload(data ?: ByteArray(0)))
    }

    @GET
    @Path("/{id}")
    @RequiresRole("ADMIN")
    fun get(@PathParam("id") id: String): Response =
        plugins.info(id)?.let { Response.ok(ServerPluginDto.of(it)).build() } ?: notFound(id)

    /** Approves the archive waiting (the one shown: [ApproveRequest.sha256]) with all it asks. */
    @POST
    @Path("/{id}/approve")
    @Consumes(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("plugin.approve", target = "plugin")
    fun approve(@PathParam("id") id: String, request: ApproveRequest?): Response = handle {
        val r = request ?: throw IllegalArgumentException("sha256 is required")
        ServerPluginDto.of(plugins.approve(id, r.sha256 ?: "", r.enable ?: true, security.currentUser.username))
    }

    /** Refuses the archive waiting: the version installed, if any, stays. */
    @DELETE
    @Path("/{id}/pending")
    @RequiresRole("ADMIN")
    @Audited("plugin.reject", target = "plugin")
    fun reject(@PathParam("id") id: String): Response = handle {
        plugins.reject(id)
        null
    }

    @PUT
    @Path("/{id}/enabled")
    @Consumes(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("plugin.enable", target = "plugin")
    fun enable(@PathParam("id") id: String, request: EnableRequest?): Response = handle {
        ServerPluginDto.of(plugins.setEnabled(id, request?.enabled ?: true))
    }

    /** Changes the settings sent (null or "": back to the default); secrets never come back. */
    @PUT
    @Path("/{id}/settings")
    @Consumes(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("plugin.settings", target = "plugin", body = false)
    fun settings(@PathParam("id") id: String, values: Map<String, Any?>?): Response = handle {
        ServerPluginDto.of(plugins.setSettings(id, values ?: emptyMap()))
    }

    @GET
    @Path("/{id}/logs")
    @RequiresRole("ADMIN")
    fun logs(@PathParam("id") id: String): List<PluginLogLine> = plugins.logs(id).reversed()

    /** Removes the plugin; `?data=true`: its tables too. */
    @DELETE
    @Path("/{id}")
    @RequiresRole("ADMIN")
    @Audited("plugin.remove", target = "plugin")
    fun remove(@PathParam("id") id: String, @QueryParam("data") data: Boolean?): Response = handle {
        plugins.remove(id, data == true)
        null
    }

    /** Any user: the client parts of the plugins running (a client downloads those it accepts). */
    @GET
    @Path("/client")
    fun clientParts(): ClientPartsDto = ClientPartsDto(
        plugins.clientParts().map { ClientPartDto(it.id, it.name, it.version, it.sha256, it.size, "/api/v2/server-plugins/${it.id}/client.tbplugin") },
    )

    @GET
    @Path("/{id}/client.tbplugin")
    @Produces("application/zip")
    fun clientArchive(@PathParam("id") id: String): Response {
        val bytes = plugins.clientArchive(id) ?: return notFound(id)
        return Response.ok(bytes).type("application/zip").header("Cache-Control", "private, max-age=300").build()
    }

    private fun notFound(id: String): Response =
        Response.status(Response.Status.NOT_FOUND).type(MediaType.APPLICATION_JSON_TYPE).entity(mapOf("error" to "No plugin $id")).build()

    private fun handle(block: () -> Any?): Response = try {
        val r = block()
        if (r == null) Response.noContent().build() else Response.ok(r).build()
    } catch (e: NoSuchElementException) {
        Response.status(Response.Status.NOT_FOUND).entity(mapOf("error" to e.message)).build()
    } catch (e: IllegalArgumentException) {
        Response.status(Response.Status.BAD_REQUEST).entity(mapOf("error" to e.message)).build()
    } catch (e: IllegalStateException) {
        // No engine
        Response.status(Response.Status.CONFLICT).entity(mapOf("error" to e.message)).build()
    } catch (e: Exception) {
        Response.status(Response.Status.INTERNAL_SERVER_ERROR).entity(mapOf("error" to (e.message ?: e.javaClass.simpleName))).build()
    }
}

/**
 * The addresses a server plugin answers, for any user: `/api/v2/plugin-api/<id>/<path>`. The plugin
 * gets the user (id, name, role) and only reads what that user may see.
 */
@Path("api/v2/plugin-api/{id}")
@Produces(MediaType.APPLICATION_JSON)
class PluginApiResource {

    private val plugins = BusinessFactory.getServerPlugins()

    @Context
    private lateinit var security: SecurityContext

    @Context
    private lateinit var uri: UriInfo

    @GET
    @Path("/{path: .*}")
    fun get(@PathParam("id") id: String, @PathParam("path") path: String): Response = answer(id, "GET", path, null)

    @POST
    @Path("/{path: .*}")
    @Consumes(MediaType.WILDCARD)
    fun post(@PathParam("id") id: String, @PathParam("path") path: String, body: String?): Response = answer(id, "POST", path, body)

    @PUT
    @Path("/{path: .*}")
    @Consumes(MediaType.WILDCARD)
    fun put(@PathParam("id") id: String, @PathParam("path") path: String, body: String?): Response = answer(id, "PUT", path, body)

    @DELETE
    @Path("/{path: .*}")
    fun delete(@PathParam("id") id: String, @PathParam("path") path: String): Response = answer(id, "DELETE", path, null)

    private fun answer(id: String, method: String, path: String, body: String?): Response {
        if ((body?.length ?: 0) > 256 * 1024) {
            return Response.status(Response.Status.REQUEST_ENTITY_TOO_LARGE).entity(mapOf("error" to "256 KB at most")).build()
        }
        val user = security.currentUser
        val query = uri.queryParameters.entries.take(50).associate { it.key to (it.value.firstOrNull() ?: "") }
        val reply = plugins.answer(id, method, "/" + path.trim('/'), query, body, PluginCaller(user.id, user.username, user.type?.name, security.scope))
            ?: return Response.status(Response.Status.NOT_FOUND).entity(mapOf("error" to "No server plugin $id running")).build()
        return Response.status(reply.status).type(MediaType.APPLICATION_JSON_TYPE).entity(reply.body).build()
    }
}

data class ServerPluginsDto(
    /** False: no engine installed, or THERMOBOX_PLUGINS=false; no plugin runs on this server. */
    val active: Boolean,
    val plugins: List<ServerPluginDto>,
)

data class PermissionDto(val key: String, val label: String, val new: Boolean = false)

data class TableDto(val name: String, val physical: String, val columns: Map<String, String>)

data class SettingDto(
    val key: String,
    val label: String,
    val type: String,
    val description: String?,
    val default: Any?,
    val secret: Boolean,
    /** The value set; never for a secret (see [set]). */
    val value: Any?,
    val set: Boolean,
)

data class PendingDto(
    val name: String,
    val version: String,
    val description: String?,
    val author: String?,
    val homepage: String?,
    val license: String?,
    val sha256: String,
    val permissions: List<PermissionDto>,
    val network: List<PermissionDto>,
    val tables: List<TableDto>,
    val clientPart: Boolean,
    val warnings: List<String>,
    /** The PluginEngine versions it works with: « 27.1 or later ». */
    val engine: String? = null,
    val engineMin: String? = null,
    val engineMax: String? = null,
)

data class ServerPluginDto(
    val id: String,
    val name: String,
    val version: String?,
    val description: String?,
    val author: String?,
    val license: String?,
    val homepage: String?,
    val installed: Boolean,
    val enabled: Boolean,
    val running: Boolean,
    val error: String?,
    val permissions: List<PermissionDto>,
    val network: List<String>,
    val tables: List<TableDto>,
    val settings: List<SettingDto>,
    val tasks: List<Map<String, Any>>,
    val routes: List<String>,
    val clientPart: Boolean,
    val approvedAt: String?,
    val approvedBy: String?,
    val sha256: String?,
    val pending: PendingDto?,
    /** The PluginEngine versions it works with: « 27.1 or later »; null when it does not say. */
    val engine: String? = null,
    val engineMin: String? = null,
    val engineMax: String? = null,
) {
    companion object {
        private fun tables(m: PluginManifest) = m.tables.map { t ->
            TableDto(t.name, PluginTables.prefix(m.id) + t.name, t.columns.associate { it.name to it.type.name.lowercase() })
        }

        private fun permissions(keys: Collection<PluginPermission>, new: Set<String> = emptySet()) =
            keys.sortedBy { it.ordinal }.map { PermissionDto(it.key, it.label, it.key in new) }

        fun of(i: ServerPluginInfo): ServerPluginDto {
            val m = i.manifest
            val s = i.state
            val p = i.pending
            return ServerPluginDto(
                id = i.id,
                name = m?.name ?: p!!.manifest.name,
                version = m?.version,
                description = m?.description,
                author = m?.author,
                license = m?.license,
                homepage = m?.homepage,
                installed = m != null && s != null,
                enabled = s?.enabled == true,
                running = i.running,
                error = i.error,
                permissions = m?.let { permissions(it.permissions) } ?: emptyList(),
                network = s?.network ?: emptyList(),
                tables = m?.let(::tables) ?: emptyList(),
                settings = m?.settings?.map { d ->
                    val v = s?.settings?.get(d.key)
                    SettingDto(d.key, d.label, d.type, d.description, if (d.secret) null else d.default, d.secret, if (d.secret) null else v, v != null)
                } ?: emptyList(),
                tasks = i.tasks.map { mapOf("name" to it.name, "minutes" to it.minutes) },
                routes = i.routes.map { "${it.method} /api/v2/plugin-api/${i.id}${it.path}" },
                clientPart = m?.client != null,
                approvedAt = s?.approvedAt,
                approvedBy = s?.approvedBy,
                sha256 = s?.sha256,
                pending = p?.let(::pending),
                engine = m?.engine?.text, engineMin = m?.engine?.min, engineMax = m?.engine?.max,
            )
        }

        private fun pending(p: PendingPlugin): PendingDto {
            val m = p.manifest
            return PendingDto(
                name = m.name, version = m.version, description = m.description, author = m.author, homepage = m.homepage, license = m.license,
                sha256 = p.sha256,
                permissions = permissions(m.permissions, p.newPermissions),
                network = m.network.map { PermissionDto(it, it, it in p.newNetwork) },
                tables = tables(m),
                clientPart = m.client != null,
                warnings = p.warnings,
                engine = m.engine?.text, engineMin = m.engine?.min, engineMax = m.engine?.max,
            )
        }
    }
}

data class ApproveRequest(var sha256: String? = null, var enable: Boolean? = null)

data class EnableRequest(var enabled: Boolean? = null)

data class ClientPartDto(val id: String, val name: String, val version: String, val sha256: String, val size: Int, val url: String)

data class ClientPartsDto(val plugins: List<ClientPartDto>)
