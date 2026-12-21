package suhareb.relay

import suhareb.relay.core.adblock.DomainFilter
import suhareb.relay.core.network.ProxyServer
import suhareb.relay.core.network.Upstream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class ProxyServerTest {
    private class DirectUpstream : Upstream {
        override fun resolve(host: String) = InetAddress.getAllByName(host).toList()
        override fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket =
            Socket().also { it.connect(InetSocketAddress(address, port), timeoutMs) }
    }

    private val loopback: InetAddress = InetAddress.getLoopbackAddress()
    private lateinit var echo: ServerSocket
    private val proxies = mutableListOf<ProxyServer>()

    @Before
    fun setUp() {
        echo = ServerSocket(0, 5, loopback)
        thread(isDaemon = true) {
            while (!echo.isClosed) {
                try {
                    val s = echo.accept()
                    thread(isDaemon = true) {
                        s.use {
                            val buf = ByteArray(1024)
                            val n = it.getInputStream().read(buf)
                            if (n > 0) it.getOutputStream().write(buf, 0, n)
                        }
                    }
                } catch (e: Exception) {
                    break
                }
            }
        }
    }

    @After
    fun tearDown() {
        echo.close()
        proxies.forEach { it.stop() }
    }

    private fun startProxy(permissive: Boolean): Int {
        val p = if (permissive) ProxyServer(0, DirectUpstream(), loopback, { true }, { true })
        else ProxyServer(0, DirectUpstream(), loopback, { true })
        proxies += p
        return p.start()
    }

    private fun readHead(input: InputStream): String {
        val out = ByteArrayOutputStream()
        while (!out.toString("ISO-8859-1").endsWith("\r\n\r\n")) {
            val b = input.read()
            if (b < 0) break
            out.write(b)
        }
        return out.toString("ISO-8859-1")
    }

    private fun exchange(port: Int, request: String): String =
        Socket(loopback, port).use { s ->
            s.soTimeout = 5000
            s.getOutputStream().write(request.toByteArray())
            readHead(s.getInputStream())
        }

    @Test
    fun connectTunnelsBytesBothWays() {
        val port = startProxy(permissive = true)
        Socket(loopback, port).use { s ->
            s.soTimeout = 5000
            val target = "127.0.0.1:${echo.localPort}"
            s.getOutputStream().write("CONNECT $target HTTP/1.1\r\nHost: $target\r\n\r\n".toByteArray())
            val head = readHead(s.getInputStream())
            assertTrue(head, head.startsWith("HTTP/1.1 200"))
            s.getOutputStream().write("ping".toByteArray())
            val reply = ByteArray(4)
            var read = 0
            while (read < 4) read += s.getInputStream().read(reply, read, 4 - read)
            assertEquals("ping", String(reply))
        }
    }

    @Test
    fun relayPingAnswersRelayOk() {
        val port = startProxy(permissive = true)
        Socket(loopback, port).use { sock ->
            sock.soTimeout = 5000
            sock.getOutputStream().write("GET /__relay/ping HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
            val head = readHead(sock.getInputStream())
            assertTrue(head, head.startsWith("HTTP/1.1 200"))
            val body = ByteArray(8)
            var read = 0
            while (read < 8) read += sock.getInputStream().read(body, read, 8 - read)
            assertEquals("relay-ok", String(body))
        }
    }

    @Test
    fun udpRelayForwardsDatagramsAndReturnsReplies() {
        val udpEcho = DatagramSocket(0, loopback)
        thread(isDaemon = true) {
            val buf = ByteArray(512)
            val p = DatagramPacket(buf, buf.size)
            try {
                udpEcho.receive(p)
                udpEcho.send(DatagramPacket(buf, p.length, p.address, p.port))
            } catch (_: Exception) {
            }
        }
        val port = startProxy(permissive = true)
        DatagramSocket().use { c ->
            c.soTimeout = 5000
            val payload = "hello".toByteArray()
            val w = ByteArray(10 + payload.size)
            w[0] = 0x52; w[1] = 1; w[2] = 0x12; w[3] = 0x34
            System.arraycopy(loopback.address, 0, w, 4, 4)
            w[8] = (udpEcho.localPort shr 8).toByte(); w[9] = udpEcho.localPort.toByte()
            System.arraycopy(payload, 0, w, 10, payload.size)
            c.send(DatagramPacket(w, w.size, loopback, port))
            val buf = ByteArray(100)
            val reply = DatagramPacket(buf, buf.size)
            c.receive(reply)
            assertEquals(2, buf[1].toInt())
            assertEquals(0x1234, ((buf[2].toInt() and 0xff) shl 8) or (buf[3].toInt() and 0xff))
            assertEquals("hello", String(buf, 10, reply.length - 10))
        }
        udpEcho.close()
    }

    @Test
    fun adBlockRefusesBlockedHostsAndAnswersBlockedDns() {
        val p = ProxyServer(
            0, DirectUpstream(), loopback, { true }, { true },
            domainFilter = DomainFilter { it.endsWith("ads.example.com") }, adBlockEnabled = { true }
        )
        proxies += p
        val port = p.start()

        assertTrue(exchange(port, "CONNECT x.ads.example.com:443 HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 403"))
        assertEquals(1L, p.blocked.get())

        val q = java.io.ByteArrayOutputStream()
        q.write(byteArrayOf(0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in "x.ads.example.com".split('.')) { q.write(label.length); q.write(label.toByteArray()) }
        q.write(0); q.write(0); q.write(1); q.write(0); q.write(1)
        val query = q.toByteArray()
        Socket(loopback, port).use { sock ->
            sock.soTimeout = 5000
            sock.getOutputStream().write(
                ("POST /__relay/dns HTTP/1.1\r\nHost: x\r\nContent-Length: ${query.size}\r\n\r\n").toByteArray() + query
            )
            val head = readHead(sock.getInputStream())
            assertTrue(head, head.startsWith("HTTP/1.1 200"))
            val len = Regex("(?i)content-length: (\\d+)").find(head)!!.groupValues[1].toInt()
            val body = ByteArray(len)
            var read = 0
            while (read < len) read += sock.getInputStream().read(body, read, len - read)
            assertEquals(1, body[7].toInt()) // one (blocked) answer
            assertEquals(0, body[3].toInt() and 0x0f)
        }
        assertEquals(2L, p.blocked.get())
    }

    @Test
    fun malformedRequestGets400() {
        val port = startProxy(permissive = true)
        assertTrue(exchange(port, "NONSENSE\r\n\r\n").startsWith("HTTP/1.1 400"))
    }

    @Test
    fun plainOriginFormRequestIsRejectedWithHelpfulMessage() {
        val port = startProxy(permissive = true)
        assertTrue(exchange(port, "GET / HTTP/1.1\r\nHost: x\r\n\r\n").startsWith("HTTP/1.1 400"))
    }

    @Test
    fun oversizedHeaderGets431() {
        val port = startProxy(permissive = true)
        // exactly one byte over the 16 KiB limit and no terminator, so the proxy has read everything when it rejects
        val prefix = "GET http://example.com/ HTTP/1.1\r\nX: "
        val big = prefix + "a".repeat(16 * 1024 + 1 - prefix.length)
        assertTrue(exchange(port, big).startsWith("HTTP/1.1 431"))
    }

    @Test
    fun loopbackDestinationsAreForbiddenByDefault() {
        val port = startProxy(permissive = false)
        val target = "127.0.0.1:${echo.localPort}"
        assertTrue(exchange(port, "CONNECT $target HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 403"))
    }

    @Test
    fun nonPrivateClientsAreDropped() {
        // default client policy rejects loopback clients, so the connection is closed without a response
        val p = ProxyServer(0, DirectUpstream(), loopback)
        proxies += p
        val port = p.start()
        Socket(loopback, port).use { s ->
            s.soTimeout = 3000
            s.getOutputStream().write("CONNECT a:1 HTTP/1.1\r\n\r\n".toByteArray())
            assertEquals(-1, s.getInputStream().read())
        }
    }

    @Test
    fun blockedClientsCannotConnect() {
        val p = ProxyServer(0, DirectUpstream(), loopback, { true }, { true })
        proxies += p
        val port = p.start()
        p.registry.setBlocked("127.0.0.1", true)
        Socket(loopback, port).use { s ->
            s.soTimeout = 3000
            s.getOutputStream().write("CONNECT a:1 HTTP/1.1\r\n\r\n".toByteArray())
            assertEquals(-1, s.getInputStream().read())
        }
    }
}
