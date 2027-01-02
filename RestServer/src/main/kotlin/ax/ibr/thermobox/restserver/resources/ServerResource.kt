package ax.ibr.thermobox.restserver.resources

import ax.ibr.thermobox.restserver.audit.Audited
import ax.ibr.thermobox.business.implementations.BusinessFactory
import ax.ibr.thermobox.business.settings.Range
import ax.ibr.thermobox.business.settings.TemperatureLimits
import ax.ibr.thermobox.business.settings.TemperatureLimitsStore
import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.restserver.branding.Logo
import ax.ibr.thermobox.restserver.branding.LogoImages
import ax.ibr.thermobox.restserver.branding.LogoSource
import ax.ibr.thermobox.restserver.branding.ServerLogo
import ax.ibr.thermobox.restserver.branding.ServerName
import ax.ibr.thermobox.restserver.monitoring.ServerMetricsDto
import ax.ibr.thermobox.restserver.source.SourceCode
import ax.ibr.thermobox.restserver.tls.HttpsEndpoint
import ax.ibr.thermobox.restserver.tls.HttpsStatus
import ax.ibr.utils.rest.PublicEndpoint
import ax.ibr.utils.rest.RequiresAuth
import ax.ibr.utils.rest.RequiresRole
import jakarta.ws.rs.Consumes
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.GET
import jakarta.ws.rs.HeaderParam
import jakarta.ws.rs.PUT
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.HttpHeaders
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.core.UriInfo
import java.util.concurrent.ConcurrentHashMap

/**
 * The ThermoBox server itself: its name, version and logo, for the clients to show (login page,
 * about page, browser tab icon, list of accounts). Reading them is public: a client needs them
 * before anyone logs in. [ServerInfoDto.displayName]: the name an ADMIN gave it ([putName]).
 *
 * The logo is the one an ADMIN gave (PUT), otherwise the logo of the website the server belongs
 * to (`thermobox.example.com` shows the logo of `example.com`), otherwise the ThermoBox logo.
 */
@Path("api/v2/server")
class ServerResource {

    @Context
    private lateinit var headers: HttpHeaders

    @Context
    private lateinit var uriInfo: UriInfo

    private val logos get() = ServerLogo.instance

    /**
     * {"name": "ThermoBox", "displayName": "Siège social", "version": "26.12.0", "apiVersions": ["v1", "v2"], "logo": "/api/v2/server/logo?v=…", "logoSource": "site"}
     *
     * Also served as GET /api/server (old API, through [ax.ibr.thermobox.restserver.filters.LegacyApi]):
     * the same keys as the 26.11 answer, which only has name, version and apiVersions ["v1"].
     */
    @GET
    @PublicEndpoint
    @Produces(MediaType.APPLICATION_JSON)
    fun info(): ServerInfoDto = ServerInfoDto.of(logos.current(host()), ServerName.instance.get())

    /**
     * Names the server (ADMIN): {"name": "Siège social"}, 60 characters at most; blank or null
     * removes it (the clients show the address again). Answers the server's information.
     */
    @PUT
    @Path("/name")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    fun putName(request: ServerNameRequest?): Response = try {
        ServerName.instance.set(request?.name)
        Response.ok(info()).build()
    } catch (e: IllegalArgumentException) {
        Response.status(Response.Status.BAD_REQUEST).entity(mapOf("error" to e.message)).build()
    } catch (e: Exception) {
        Response.status(Response.Status.INTERNAL_SERVER_ERROR)
            .entity(mapOf("error" to "The data folder is not writable: ${e.message}")).build()
    }

    /** Removes the name of the server (ADMIN). */
    @DELETE
    @Path("/name")
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    fun deleteName(): Response = putName(null)

    /**
     * The logo in its own format (the ThermoBox logo is an SVG). With `?size=N`, a PNG whose
     * largest side is at most N pixels when the logo can be resized (PNG, JPEG, GIF, and the
     * ThermoBox logo); an SVG, ICO or WebP logo is always served as it is. `?v=` (given by
     * GET /api/v2/server) only makes the URL change with the logo.
     */
    @GET
    @Path("/logo")
    @PublicEndpoint
    fun logo(
        @QueryParam("size") size: Int?,
        @QueryParam("v") v: String?,
        @HeaderParam("If-None-Match") clientEtag: String?,
    ): Response {
        val current = logos.current(host())
        val served = if (size != null && size > 0) resized(current, size) else current
        val etag = "\"${served.version}\""
        val response = if (clientEtag == etag) Response.notModified() else Response.ok(served.bytes, served.type)
        response
            .header("ETag", etag)
            // With the version in the URL, the image under that URL never changes
            .header("Cache-Control", if (v != null && v == current.version) "public, max-age=604800" else "public, max-age=300")
            .header("Vary", "Host, X-Forwarded-Host")
            .header("X-Content-Type-Options", "nosniff")
        // An SVG opened on its own runs nothing and loads nothing
        if (served.isSvg) response.header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox")
        return response.build()
    }

    /**
     * Replaces the logo (ADMIN): the body is the image, PNG, JPEG or GIF (kept as a PNG of at most
     * 1024 pixels), or SVG (without scripts), 5 MB at most.
     */
    @PUT
    @Path("/logo")
    @Consumes(MediaType.WILDCARD)
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("logo.set", body = false)
    fun putLogo(data: ByteArray?): Response = try {
        logos.setCustom(data ?: ByteArray(0))
        Response.ok(info()).build()
    } catch (e: IllegalArgumentException) {
        Response.status(Response.Status.BAD_REQUEST).entity(mapOf("error" to e.message)).build()
    } catch (e: Exception) {
        Response.status(Response.Status.INTERNAL_SERVER_ERROR)
            .entity(mapOf("error" to "The data folder is not writable: ${e.message}")).build()
    }

    /** Back to the automatic logo: the website's, otherwise ThermoBox's (ADMIN). */
    @DELETE
    @Path("/logo")
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("logo.reset")
    fun deleteLogo(): Response {
        logos.deleteCustom()
        return Response.ok(info()).build()
    }

    /**
     * Temperatures the server accepts (Celsius): readings of the devices or added by hand
     * outside [measurement] are refused (a device's are dropped as sensor errors), and so are
     * setpoints outside [setpoint]. Every user may read them, to bound their inputs.
     */
    @GET
    @Path("/limits")
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresAuth
    fun limits(): TemperatureLimitsDto = TemperatureLimitsDto.of(TemperatureLimitsStore.instance.get())

    /** {"measurement": {"min": -10, "max": 60}, "setpoint": {"min": 5, "max": 35}}; a missing part is kept (ADMIN). */
    @PUT
    @Path("/limits")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("limits.set")
    fun setLimits(request: TemperatureLimitsDto?): Response {
        val current = TemperatureLimitsStore.instance.get()
        return try {
            val limits = TemperatureLimits(
                request?.measurement?.toRange(current.measurement) ?: current.measurement,
                request?.setpoint?.toRange(current.setpoint) ?: current.setpoint,
            )
            TemperatureLimitsStore.instance.set(limits)
            Response.ok(TemperatureLimitsDto.of(limits)).build()
        } catch (e: IllegalArgumentException) {
            Response.status(Response.Status.BAD_REQUEST).entity(mapOf("error" to e.message)).build()
        } catch (e: Exception) {
            Response.status(Response.Status.INTERNAL_SERVER_ERROR)
                .entity(mapOf("error" to "The data folder is not writable: ${e.message}")).build()
        }
    }

    /** Back to the default limits (-10 to 50 °C for both) (ADMIN). */
    @DELETE
    @Path("/limits")
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("limits.reset")
    fun resetLimits(): TemperatureLimitsDto {
        TemperatureLimitsStore.instance.reset()
        return TemperatureLimitsDto.of(TemperatureLimitsStore.instance.get())
    }

    /** What the server process uses right now: CPU, memory, threads (ADMIN; see ServerMetricsDto). */
    /**
     * Where the sources of this server are (AGPL-3.0, section 13), for everyone, signed in or not:
     * {"license": "AGPL-3.0", "url": "https://github.com/…", "official": "https://github.com/IbraxTheKing/ThermoBox",
     *  "modified": false, "origin": "build", "note": null, "version": "27.1.0", "commit": "1c140ea…",
     *  "commitUrl": "https://github.com/…/tree/1c140ea…", "buildSource": "https://github.com/…"}
     *
     * `url`: what an ADMIN set (their fork), else THERMOBOX_SOURCE_URL, else the repository the build
     * comes from. `modified`: the sources are not the official repository's.
     */
    @GET
    @Path("/source")
    @PublicEndpoint
    @Produces(MediaType.APPLICATION_JSON)
    fun source(): SourceDto = SourceDto.of(SourceCode.instance)

    /**
     * Where the sources of this server are (ADMIN), when it runs a fork: {"url": "https://…", "note": "…"}.
     * The note (500 characters) says what the fork changes. A blank URL goes back to the build's.
     */
    @PUT
    @Path("/source")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("source.set")
    fun putSource(request: SourceRequest?): Response = try {
        SourceCode.instance.set(request?.url, request?.note)
        Response.ok(source()).build()
    } catch (e: IllegalArgumentException) {
        Response.status(Response.Status.BAD_REQUEST).entity(mapOf("error" to e.message)).build()
    } catch (e: Exception) {
        Response.status(Response.Status.INTERNAL_SERVER_ERROR)
            .entity(mapOf("error" to "The data folder is not writable: ${e.message}")).build()
    }

    /** Back to the sources of the build (ADMIN). */
    @DELETE
    @Path("/source")
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("source.reset")
    fun deleteSource(): Response = putSource(null)

    /** HTTPS of the server: on or off, its port, its certificate (ADMIN). */
    @GET
    @Path("/https")
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    fun https(): HttpsStatus = HttpsEndpoint.instance.status()

    /**
     * {"enabled": true}: the API answers in HTTPS too, at once and after each start; HTTP goes on
     * answering (only the machine can turn it off: THERMOBOX_HTTP_ENABLED). 409 when the machine decides (THERMOBOX_HTTPS) or when it cannot start.
     */
    @PUT
    @Path("/https")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    @Audited("https.set")
    fun putHttps(request: HttpsRequest?): Response = try {
        val on = request?.enabled ?: throw IllegalArgumentException("enabled is required")
        HttpsEndpoint.instance.set(on)
        Response.ok(HttpsEndpoint.instance.status()).build()
    } catch (e: IllegalArgumentException) {
        Response.status(Response.Status.BAD_REQUEST).entity(mapOf("error" to e.message)).build()
    } catch (e: IllegalStateException) {
        Response.status(Response.Status.CONFLICT).entity(mapOf("error" to e.message)).build()
    } catch (e: Exception) {
        Response.status(Response.Status.INTERNAL_SERVER_ERROR)
            .entity(mapOf("error" to "The data folder is not writable: ${e.message}")).build()
    }

    @GET
    @Path("/metrics")
    @Produces(MediaType.APPLICATION_JSON)
    @RequiresRole("ADMIN")
    fun metrics(): ServerMetricsDto = ServerMetricsDto.now()

    /**
     * The name the client used to reach the server (without the port), behind a reverse proxy too when
     * it is a trusted one (otherwise ClientAddressFilter removed its headers).
     */
    private fun host(): String? {
        val raw = headers.getHeaderString("X-Forwarded-Host")?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            ?: headers.getHeaderString(HttpHeaders.HOST)
            ?: uriInfo.requestUri.host
        return raw?.substringBefore(':')
    }

    private fun resized(logo: Logo, size: Int): Logo = when {
        logo.source == LogoSource.DEFAULT ->
            ServerLogo.DEFAULT_PNG.entries.firstOrNull { it.key >= size }?.value ?: ServerLogo.DEFAULT_PNG.getValue(ServerLogo.DEFAULT_PNG_SIZES.last())
        LogoImages.isRaster(logo.type) -> {
            if (RESIZED.size > 64) RESIZED.clear()
            RESIZED.computeIfAbsent("${logo.version}-$size") {
                runCatching { Logo(LogoImages.toPng(logo.bytes, minOf(size, LogoImages.MAX_SIDE)), LogoImages.PNG, logo.source) }.getOrDefault(logo)
            }
        }
        else -> logo
    }

    private companion object {
        val RESIZED = ConcurrentHashMap<String, Logo>()
    }
}

/**
 * [version]: tag of the release ("26.12.0", "26.12.0-rc.2"), or "dev" for a build without a version.
 * [apiVersions]: the REST APIs this server answers, oldest first ("v1": /api/…, "v2": /api/v2/…).
 */
data class ServerInfoDto(
    val name: String,
    val version: String,
    val apiVersions: List<String>,
    val logo: String,
    val logoSource: String,
    /** What this server can do beyond the API of its version, for the clients to show it. */
    val features: List<String> = FEATURES,
    /** The name an ADMIN gave the server, null when none ([name] is always "ThermoBox", the product). */
    val displayName: String? = null,
    /** Where its sources are (AGPL-3.0): GET /api/v2/server/source says more. */
    val source: String? = null,
    val license: String = SourceCode.LICENSE,
    /** The port where it also answers in HTTPS, null when HTTPS is off. */
    val httpsPort: Int? = null,
    /** Who may create an account: public, invitation, admin or disabled; null: a server before 27.1.1. */
    val registration: String? = null,
) {
    companion object {
        val API_VERSIONS = listOf("v1", "v2")

        /**
         * Import of accounts (users/import), provisional passwords and their change (auth/password),
         * the name of the server (PUT server/name), the plugin engine that can be installed
         * (plugin-engine), at a version of one's choice (plugin-engine-versions).
         */
        val FEATURES = listOf("user-import", "provisional-passwords", "server-name", "source-code", "plugin-engine", "plugin-engine-versions")

        /** With « server-plugins » once the engine is installed: the clients show nothing of the plugins without it. */
        fun features(): List<String> =
            FEATURES + listOfNotNull("https", "server-plugins".takeIf { runCatching { BusinessFactory.getServerPlugins().active }.getOrDefault(false) })

        fun of(logo: Logo, displayName: String? = null) = ServerInfoDto(
            "ThermoBox", BuildInfo.text, API_VERSIONS, "/api/v2/server/logo?v=${logo.version}", logo.source.name.lowercase(),
            features = features(),
            displayName = displayName,
            source = runCatching { SourceCode.instance.url() }.getOrDefault(BuildInfo.source),
            httpsPort = runCatching { HttpsEndpoint.instance.port }.getOrNull(),
            registration = runCatching { BusinessFactory.getRegistrationConfig().mode.name.lowercase() }.getOrNull(),
        )
    }
}

data class HttpsRequest(var enabled: Boolean? = null)

/** GET /api/v2/server/source */
data class SourceDto(
    val license: String,
    val url: String,
    val official: String,
    val modified: Boolean,
    /** admin, environment or build */
    val origin: String,
    val note: String?,
    val version: String,
    val commit: String?,
    val commitUrl: String?,
    /** The repository the build was made from (the workflows write it in). */
    val buildSource: String,
) {
    companion object {
        fun of(code: SourceCode): SourceDto {
            val url = code.url()
            // The commit of the build is a commit of the build's repository, not of a fork set afterwards
            val commitUrl = SourceCode.commitUrl(BuildInfo.source, BuildInfo.commit)
            return SourceDto(
                SourceCode.LICENSE, url, BuildInfo.OFFICIAL_SOURCE,
                !url.equals(BuildInfo.OFFICIAL_SOURCE, ignoreCase = true) || !BuildInfo.source.equals(BuildInfo.OFFICIAL_SOURCE, ignoreCase = true),
                code.origin(), code.custom().note, BuildInfo.text, BuildInfo.commit, commitUrl, BuildInfo.source,
            )
        }
    }
}

/** PUT /api/v2/server/source */
class SourceRequest {
    var url: String? = null
    var note: String? = null
}

/** PUT /api/v2/server/name */
class ServerNameRequest {
    var name: String? = null
}

/** A range in JSON; a missing bound keeps its current value. */
class RangeDto {
    var min: Float? = null
    var max: Float? = null

    fun toRange(current: Range) = Range(min ?: current.min, max ?: current.max)

    companion object {
        fun of(r: Range) = RangeDto().apply { min = r.min; max = r.max }
    }
}

class TemperatureLimitsDto {
    var measurement: RangeDto? = null
    var setpoint: RangeDto? = null

    companion object {
        fun of(l: TemperatureLimits) = TemperatureLimitsDto().apply {
            measurement = RangeDto.of(l.measurement)
            setpoint = RangeDto.of(l.setpoint)
        }
    }
}
