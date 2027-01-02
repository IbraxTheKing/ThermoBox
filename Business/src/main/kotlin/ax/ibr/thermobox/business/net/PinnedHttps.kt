package ax.ibr.thermobox.business.net

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Names of the headers in lower case. */
class PinnedAnswer(val status: Int, val headers: Map<String, List<String>>, val body: ByteArray) {
    fun header(name: String): String? = headers[name.lowercase()]?.firstOrNull()
}

/** The answer is larger than what was accepted. */
class AnswerTooLargeException(message: String) : IOException(message)

/**
 * HTTPS requests that leave from the server towards an address someone else chose (a plugin, a
 * webhook, the name of a site), for which the local network is out of bounds.
 *
 * Checking the address of a host, then giving its *name* to an HTTP client, leaves a gap: the
 * client resolves the name again, and a DNS server that changes its answer in between (DNS
 * rebinding) sends the request to 127.0.0.1 or to a router. Here the name is resolved once: every
 * address is checked ([allowed]), and the connection goes to one of those very addresses. The
 * certificate is still checked against the name, as by any HTTPS client.
 *
 * HTTP/1.1, one request per connection, redirections given back as they are (they could lead
 * anywhere). [send] never lasts more than its timeout, whatever the other side does.
 */
class PinnedHttps(
    private val allowed: (InetAddress) -> Boolean,
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    private val tls: () -> SSLSocketFactory = { SSLSocketFactory.getDefault() as SSLSocketFactory },
    private val connectTimeout: Duration = Duration.ofSeconds(5),
) {

    /**
     * @param truncate past [maxBody], the answer is cut there instead of refused
     * @throws IllegalArgumentException [uri] is not HTTPS, or leads to a refused address
     * @throws IOException no connection, no answer in time, an answer that is not HTTP or too large
     */
    fun send(
        method: String, uri: URI, headers: Map<String, String>, body: ByteArray?,
        timeout: Duration, maxBody: Int, truncate: Boolean = false,
    ): PinnedAnswer {
        require(uri.scheme.equals("https", ignoreCase = true)) { "Only HTTPS addresses" }
        val host = uri.host?.trim('[', ']')?.takeIf { it.isNotEmpty() } ?: throw IllegalArgumentException("The URL has no host")
        val port = if (uri.port == -1) 443 else uri.port
        val head = head(method, uri, port, headers, body)

        val addresses = try { resolve(host) } catch (e: UnknownHostException) { throw IOException("Unknown host: $host") }
        if (addresses.isEmpty()) throw IOException("Unknown host: $host")
        // One refused address is enough: a name that also leads to the local network is not a public site
        addresses.firstOrNull { !allowed(it) }?.let { throw IllegalArgumentException("$host is on a private or local network (${it.hostAddress}): refused") }

        val end = System.nanoTime() + timeout.toNanos()
        val raw = connect(addresses, port, end)
        // Closing the socket is what ends a read or a write that waits
        var late = false
        val alarm = TIMER.schedule({ late = true; runCatching { raw.close() } }, maxOf(1, end - System.nanoTime()), TimeUnit.NANOSECONDS)
        try {
            val socket = tls().createSocket(raw, host, port, true) as SSLSocket
            socket.sslParameters = socket.sslParameters.apply {
                endpointIdentificationAlgorithm = "HTTPS"
                if (!isAddress(host)) serverNames = listOf(SNIHostName(host))
            }
            socket.startHandshake()
            val out = socket.outputStream
            out.write(head)
            if (body != null) out.write(body)
            out.flush()
            return read(socket.inputStream.buffered(), method, maxBody, truncate)
        } catch (e: IOException) {
            if (late) throw IOException("no answer within ${timeout.toSeconds()} s")
            throw e
        } finally {
            alarm.cancel(false)
            runCatching { raw.close() }
        }
    }

    private fun connect(addresses: List<InetAddress>, port: Int, end: Long): Socket {
        var failure: IOException? = null
        for (address in addresses) {
            val left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())
            if (left <= 0) break
            // A direct connection: no proxy of the JVM, which would resolve the name by itself
            val socket = Socket(java.net.Proxy.NO_PROXY)
            try {
                socket.connect(InetSocketAddress(address, port), minOf(left, connectTimeout.toMillis()).toInt().coerceAtLeast(1))
                socket.tcpNoDelay = true
                return socket
            } catch (e: IOException) {
                runCatching { socket.close() }
                failure = e
            }
        }
        throw failure ?: IOException("no connection in time")
    }

    private fun head(method: String, uri: URI, port: Int, headers: Map<String, String>, body: ByteArray?): ByteArray {
        require(TOKEN.matches(method)) { "Invalid method" }
        val target = uri.rawPath.orEmpty().ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
        val text = StringBuilder("$method $target HTTP/1.1\r\n")
        text.append("Host: ${uri.host}${if (port == 443) "" else ":$port"}\r\n")
        for ((name, value) in headers) {
            require(TOKEN.matches(name) && name.lowercase() !in OWN_HEADERS) { "Header $name is not allowed" }
            require(value.none { it == '\r' || it == '\n' || it == '\u0000' }) { "Header $name: invalid value" }
            text.append("$name: $value\r\n")
        }
        if (body != null || method in setOf("POST", "PUT", "PATCH")) text.append("Content-Length: ${body?.size ?: 0}\r\n")
        text.append("Connection: close\r\n\r\n")
        return text.toString().toByteArray(Charsets.ISO_8859_1)
    }

    // ------------------------------------------------------------------ the answer

    private class Lines(val input: InputStream) {
        private var left = MAX_HEAD

        fun next(): String {
            val line = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) throw EOFException("the connection was closed before the end of the answer")
                if (--left < 0) throw IOException("the headers of the answer are too large")
                if (b == '\n'.code) break
                line.write(b)
            }
            return line.toString(Charsets.ISO_8859_1).trimEnd('\r')
        }
    }

    private fun read(input: InputStream, method: String, max: Int, truncate: Boolean): PinnedAnswer {
        val lines = Lines(input)
        var status: Int
        var headers: Map<String, List<String>>
        do {
            status = STATUS.find(lines.next())?.groupValues?.get(1)?.toInt() ?: throw IOException("not an HTTP answer")
            val h = LinkedHashMap<String, MutableList<String>>()
            while (true) {
                val line = lines.next()
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) throw IOException("invalid header in the answer")
                h.getOrPut(line.take(colon).trim().lowercase()) { ArrayList() } += line.substring(colon + 1).trim()
            }
            headers = h
            if (status == 101) throw IOException("unexpected answer 101")
        } while (status < 200)

        if (method == "HEAD" || status == 204 || status == 304) return PinnedAnswer(status, headers, ByteArray(0))
        val out = Limited(max, truncate)
        val encoding = headers["transfer-encoding"]?.joinToString(",")?.lowercase()
        val length = headers["content-length"]?.distinct()
        when {
            encoding != null -> {
                if (encoding.trim() != "chunked") throw IOException("unsupported Transfer-Encoding")
                chunks(input, out)
            }
            length != null -> {
                val n = length.singleOrNull()?.toLongOrNull()?.takeIf { it >= 0 } ?: throw IOException("invalid Content-Length")
                copy(input, out, n)
            }
            else -> copy(input, out, null)
        }
        return PinnedAnswer(status, headers, out.bytes.toByteArray())
    }

    private class Limited(private val max: Int, private val truncate: Boolean) {
        val bytes = ByteArrayOutputStream()
        var full = false

        fun write(chunk: ByteArray, n: Int) {
            if (bytes.size() + n > max) {
                if (!truncate) throw AnswerTooLargeException("the answer is larger than $max bytes")
                bytes.write(chunk, 0, max - bytes.size())
                full = true
            } else bytes.write(chunk, 0, n)
        }
    }

    /** [length] bytes, or up to the end of the connection (null). */
    private fun copy(input: InputStream, out: Limited, length: Long?) {
        val buffer = ByteArray(16 * 1024)
        var left = length ?: Long.MAX_VALUE
        while (left > 0 && !out.full) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) {
                if (length != null) throw EOFException("the connection was closed before the end of the answer")
                return
            }
            out.write(buffer, n)
            left -= n
        }
    }

    private fun chunks(input: InputStream, out: Limited) {
        while (!out.full) {
            val size = Lines(input).next().substringBefore(';').trim().toLongOrNull(16)?.takeIf { it >= 0 } ?: throw IOException("invalid chunk in the answer")
            if (size == 0L) return // the trailers, if any, are not read: the connection is closed
            copy(input, out, size)
            if (!out.full && Lines(input).next().isNotEmpty()) throw IOException("invalid chunk in the answer")
        }
    }

    private companion object {
        const val MAX_HEAD = 64 * 1024
        val STATUS = Regex("^HTTP/1\\.[01] (\\d{3})(?: .*)?$")
        val TOKEN = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]{1,64}$")
        val OWN_HEADERS = setOf("host", "connection", "content-length", "transfer-encoding", "expect", "upgrade")

        fun isAddress(host: String) = ':' in host || host.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))

        /** One thread for every deadline, gone when nothing is sent. */
        val TIMER = ScheduledThreadPoolExecutor(1) { r -> Executors.defaultThreadFactory().newThread(r).apply { name = "pinned-https-deadline"; isDaemon = true } }.apply {
            removeOnCancelPolicy = true
            setKeepAliveTime(30, TimeUnit.SECONDS)
            allowCoreThreadTimeOut(true)
        }
    }
}
