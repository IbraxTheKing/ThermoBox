package ax.ibr.thermobox.restserver.filters

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CorsPolicyTest {

    private fun policy(vararg env: Pair<String, String>) = CorsPolicy.fromEnvironment(env.associate { (k, v) -> "THERMOBOX_CORS_$k" to v })

    @Test
    fun `without a setting, every origin, as in 27-1-0`() {
        for (p in listOf(policy(), policy("ALLOWED_ORIGINS" to ""), policy("ALLOWED_ORIGINS" to "*"))) {
            assertEquals("*", p.answer("https://anyone.example"))
            assertFalse(p.credentials)
        }
    }

    @Test
    fun `a list, and the applications`() {
        val p = policy("ALLOWED_ORIGINS" to "https://client.example.com/, http://192.168.1.20:4200")
        assertEquals("https://client.example.com", p.answer("https://client.example.com"))
        assertEquals("http://192.168.1.20:4200", p.answer("http://192.168.1.20:4200"))
        for (bad in listOf("https://client.example.com.evil.org", "http://client.example.com", "https://client.example.com:8443", "null", "https://evil.org")) assertNull(p.answer(bad), bad)
        assertNull(p.answer(null))
        for (app in CorsPolicy.APPS) assertTrue(p.allows(app), app)
        assertFalse(policy("ALLOWED_ORIGINS" to "https://client.example.com", "ALLOW_APPS" to "false").allows("tauri://localhost"))
    }

    @Test
    fun `methods and headers`() {
        val p = policy("ALLOWED_ORIGINS" to "https://a.example", "ALLOWED_METHODS" to "get,post", "ALLOWED_HEADERS" to "Authorization")
        assertTrue(p.allowsMethod("GET"))
        assertFalse(p.allowsMethod("DELETE"))
        assertEquals(listOf("Authorization"), p.headers)
        // PATCH was never announced
        assertFalse(policy().allowsMethod("PATCH"))
    }

    @Test
    fun `what cannot be used stops the server`() {
        assertThrows(IllegalStateException::class.java) { policy("ALLOW_CREDENTIALS" to "true") }
        assertTrue(policy("ALLOW_CREDENTIALS" to "true", "ALLOWED_ORIGINS" to "https://a.example").credentials)
        for (bad in listOf("client.example.com", "https://a.example/app", "https://a.example,*", "https://*.example.com")) {
            assertThrows(IllegalStateException::class.java, { policy("ALLOWED_ORIGINS" to bad) }, bad)
        }
    }
}
