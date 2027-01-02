package ax.ibr.thermobox.business.registration

import java.net.Inet6Address
import java.net.InetAddress
import java.time.Duration

/**
 * Registrations per address and in all, over a period. Apart from the limit of the logins
 * ([ax.ibr.thermobox.business.security.RateLimiter], per account): one never uses up the other.
 *
 * Every attempt counts, refused ones too: otherwise the answer « already taken » could be asked
 * without end to learn who has an account. An IPv6 address counts as its /64, what one customer
 * is given: each of its addresses would else have its own count.
 */
class RegistrationLimiter(private val config: RegistrationConfig, private val now: () -> Long = { System.nanoTime() }) {

    private class Count(val since: Long, var n: Int)

    private val perAddress = HashMap<String, Count>()
    private var total: Count? = null

    /** Counts an attempt from [address]; null when it may go on, else how long to wait. */
    @Synchronized
    fun attempt(address: InetAddress?): Duration? {
        val at = now()
        val window = config.window.toNanos()
        fun old(c: Count) = at - c.since >= window
        if (perAddress.size >= MAX_ADDRESSES) perAddress.values.removeIf(::old)

        val key = key(address)
        val mine = perAddress[key]?.takeUnless(::old)
        if (config.maxPerAddress > 0 && mine != null && mine.n >= config.maxPerAddress) return Duration.ofNanos(window - (at - mine.since))
        val all = total?.takeUnless(::old)
        if (config.maxTotal > 0 && all != null && all.n >= config.maxTotal) return Duration.ofNanos(window - (at - all.since))

        // Without a limit per address there is nothing to remember of each
        if (config.maxPerAddress > 0) {
            if (mine != null) mine.n++ else if (perAddress.size < MAX_ADDRESSES) perAddress[key] = Count(at, 1) else return config.window
        }
        if (all != null) all.n++ else total = Count(at, 1)
        return null
    }

    companion object {
        private const val MAX_ADDRESSES = 10_000

        internal fun key(a: InetAddress?): String = when (a) {
            null -> "?"
            is Inet6Address -> a.address.take(8).joinToString("") { "%02x".format(it) } + "/64"
            else -> a.hostAddress
        }
    }
}
