package ax.ibr.thermobox.restserver.source

import ax.ibr.thermobox.business.update.BuildInfo
import ax.ibr.thermobox.restserver.resources.SourceDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files

class SourceCodeTest {

    @Test
    fun `the build's repository by default, the environment's, then the admin's fork`() {
        val dir = Files.createTempDirectory("tb-source")
        assertEquals(BuildInfo.source, SourceCode(dir, emptyMap()).url())
        assertEquals("build", SourceCode(dir, emptyMap()).origin())

        val env = mapOf("THERMOBOX_SOURCE_URL" to "https://git.example.org/acme/thermobox/")
        assertEquals("https://git.example.org/acme/thermobox", SourceCode(dir, env).url())
        assertEquals("environment", SourceCode(dir, env).origin())

        val code = SourceCode(dir, env)
        code.set(" https://github.com/acme/ThermoBox ", "Capteurs Zigbee en plus")
        assertEquals("https://github.com/acme/ThermoBox", SourceCode(dir, env).url())
        assertEquals("Capteurs Zigbee en plus", SourceCode(dir, env).custom().note)
        assertEquals("admin", SourceCode(dir, env).origin())

        val dto = SourceDto.of(SourceCode(dir, env))
        assertTrue(dto.modified)
        assertEquals("AGPL-3.0", dto.license)

        code.set("  ", "ignored")
        assertNull(SourceCode(dir, env).custom().url)
        assertNull(SourceCode(dir, env).custom().note)
        assertEquals("environment", SourceCode(dir, env).origin())
    }

    @Test
    fun `only http(s) addresses, a note of 500 characters at most`() {
        val code = SourceCode(Files.createTempDirectory("tb-source"), emptyMap())
        assertThrows(IllegalArgumentException::class.java) { code.set("javascript:alert(1)", null) }
        assertThrows(IllegalArgumentException::class.java) { code.set("ftp://example.org/src", null) }
        assertThrows(IllegalArgumentException::class.java) { code.set("https://user:pass@example.org/src", null) }
        assertThrows(IllegalArgumentException::class.java) { code.set("https://example.org/" + "x".repeat(400), null) }
        assertThrows(IllegalArgumentException::class.java) { code.set("https://example.org/src", "x".repeat(501)) }
        assertThrows(IllegalArgumentException::class.java) { code.set("https://example.org/src", "bad\u0007note") }
        // An invalid THERMOBOX_SOURCE_URL is ignored: the build's repository then
        assertEquals(BuildInfo.source, SourceCode(Files.createTempDirectory("tb-source"), mapOf("THERMOBOX_SOURCE_URL" to "nope")).url())
    }

    @Test
    fun `the official build is not modified, a link to its commit on GitHub and GitLab`() {
        val dto = SourceDto.of(SourceCode(Files.createTempDirectory("tb-source"), emptyMap()))
        assertEquals(BuildInfo.OFFICIAL_SOURCE, dto.official)
        assertFalse(dto.modified && BuildInfo.source == BuildInfo.OFFICIAL_SOURCE)
        assertEquals("https://github.com/a/b/tree/abc1234", SourceCode.commitUrl("https://github.com/a/b", "abc1234"))
        assertEquals("https://gitlab.com/a/b/-/tree/abc1234", SourceCode.commitUrl("https://gitlab.com/a/b", "abc1234"))
        assertNull(SourceCode.commitUrl("https://example.org/b", "abc1234"))
        assertNull(SourceCode.commitUrl("https://github.com/a/b", null))
    }
}
