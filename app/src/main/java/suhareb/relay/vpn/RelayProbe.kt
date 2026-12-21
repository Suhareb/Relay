package suhareb.relay.vpn

import java.io.BufferedInputStream
import java.io.DataInputStream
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

/** Sends a DNS query to the sharing phone's filtered DNS endpoint and returns the raw DNS answer. */
fun relayDns(newSocket: () -> Socket, host: String, port: Int, query: ByteArray, timeoutMs: Int = 6000): ByteArray {
    val s = newSocket()
    try {
        s.connect(InetSocketAddress(host, port), 3000)
        s.soTimeout = timeoutMs
        s.getOutputStream().apply {
            write(
                ("POST /__relay/dns HTTP/1.1\r\nHost: relay\r\nContent-Type: application/dns-message\r\n" +
                    "Content-Length: ${query.size}\r\nConnection: close\r\n\r\n").toByteArray()
            )
            write(query)
            flush()
        }
        val input = BufferedInputStream(s.getInputStream())
        val head = StringBuilder()
        var state = 0
        while (true) {
            val b = input.read()
            if (b < 0 || head.length > 4096) throw IOException("Bad DNS reply")
            head.append(b.toChar())
            state = when {
                b == 13 && (state == 0 || state == 2) -> state + 1
                b == 10 && (state == 1 || state == 3) -> state + 1
                b == 13 -> 1
                else -> 0
            }
            if (state == 4) break
        }
        if (!head.startsWith("HTTP/1.1 200")) throw IOException("DNS refused")
        val length = Regex("(?i)content-length:\\s*(\\d+)").find(head)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw IOException("No length")
        if (length !in 12..65535) throw IOException("Bad length")
        return ByteArray(length).also { DataInputStream(input).readFully(it) }
    } finally {
        try { s.close() } catch (_: IOException) {}
    }
}
