package suhareb.relay.vpn

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** Sends a plain HTTP GET to a Relay phone's control endpoint and returns the raw reply (first 1 KB). */
fun relayRequest(newSocket: () -> Socket, host: String, port: Int, path: String, timeoutMs: Int = 3000): String {
    val s = newSocket()
    try {
        s.connect(InetSocketAddress(host, port), timeoutMs)
        s.soTimeout = timeoutMs
        s.getOutputStream().apply {
            write("GET $path HTTP/1.1\r\nHost: relay\r\nConnection: close\r\n\r\n".toByteArray())
            flush()
        }
        val buf = ByteArray(1024)
        var total = 0
        val input = s.getInputStream()
        while (total < buf.size) {
            val n = input.read(buf, total, buf.size - total)
            if (n < 0) break
            total += n
        }
        return String(buf, 0, total, Charsets.ISO_8859_1)
    } finally {
        try { s.close() } catch (_: IOException) {}
    }
}

/** True if a Relay proxy answers at [host]:[port]. */
fun isRelayHost(newSocket: () -> Socket, host: String, port: Int): Boolean =
    try {
        relayRequest(newSocket, host, port, "/__relay/ping", 2000).contains("relay-ok")
    } catch (_: IOException) {
        false
    }
