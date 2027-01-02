package ax.ibr.thermobox.business.registration

import ax.ibr.thermobox.common.config.ServerEnvironment
import java.time.Duration

/** Who may create an account with POST /api/v2/users. An ADMIN always may, signed in. */
enum class RegistrationMode {
    /** Nobody: the server takes no registration. */
    DISABLED,
    /** Anyone (the account sees no room until an ADMIN gives it an access). */
    PUBLIC,
    /** Whoever has an invitation made by an ADMIN ([Invitations]). */
    INVITATION,
    /** Only an ADMIN: the clients say to ask one. */
    ADMIN,
}

/**
 * - `THERMOBOX_REGISTRATION_MODE`: `public` (default, as before 27.1.1), `invitation`, `admin` or `disabled`
 * - `THERMOBOX_REGISTRATION_MAX_PER_IP`: attempts of one address per period (20; 0: no limit)
 * - `THERMOBOX_REGISTRATION_MAX_TOTAL`: attempts of everyone per period (200; 0: no limit)
 * - `THERMOBOX_REGISTRATION_WINDOW_MINUTES`: the period (60)
 *
 * A value that cannot be used stops the server: a typo must not leave the registrations open.
 */
data class RegistrationConfig(
    val mode: RegistrationMode = RegistrationMode.PUBLIC,
    val maxPerAddress: Int = 20,
    val maxTotal: Int = 200,
    val window: Duration = Duration.ofMinutes(60),
) {
    companion object {
        fun fromEnvironment(env: Map<String, String> = ServerEnvironment.variables): RegistrationConfig {
            fun v(name: String) = env[name]?.trim()?.takeIf { it.isNotEmpty() }
            fun number(name: String, default: Int, range: IntRange): Int {
                val s = v(name) ?: return default
                return s.toIntOrNull()?.takeIf { it in range } ?: error("$name=$s is not valid: a number from ${range.first} to ${range.last}")
            }
            val mode = v("THERMOBOX_REGISTRATION_MODE")
            return RegistrationConfig(
                mode = if (mode == null) RegistrationMode.PUBLIC else RegistrationMode.entries.firstOrNull { it.name.equals(mode, ignoreCase = true) }
                    ?: error("THERMOBOX_REGISTRATION_MODE=$mode is not valid: disabled, public, invitation or admin"),
                maxPerAddress = number("THERMOBOX_REGISTRATION_MAX_PER_IP", 20, 0..100_000),
                maxTotal = number("THERMOBOX_REGISTRATION_MAX_TOTAL", 200, 0..1_000_000),
                window = Duration.ofMinutes(number("THERMOBOX_REGISTRATION_WINDOW_MINUTES", 60, 1..10_080).toLong()),
            )
        }
    }
}
