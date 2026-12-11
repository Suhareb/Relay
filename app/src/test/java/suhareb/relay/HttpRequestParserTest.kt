package suhareb.relay

import suhareb.relay.core.network.HttpRequestParser
import suhareb.relay.core.network.ProxyException
import suhareb.relay.core.network.isPublicDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress

class HttpRequestParserTest {
    private fun parse(s: String) = HttpRequestParser.parse(s.byteInputStream(Charsets.ISO_8859_1))

    @Test fun parsesConnect() {
        val r = parse("CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n\r\n")
        assertEquals("CONNECT", r.method)
        assertEquals("example.com:443", r.target)
        assertEquals(1, r.headers.size)
    }

    @Test fun rejectsBadVersion() = expect400("GET / HTTP/2\r\n\r\n")
    @Test fun rejectsBadHeader() = expect400("GET http://a/ HTTP/1.1\r\nnocolon\r\n\r\n")
    @Test fun rejectsTruncated() = expect400("GET http://a/ HTTP/1.1\r\nHost: a")

    private fun expect400(raw: String) {
        try { parse(raw); fail("expected ProxyException") } catch (e: ProxyException) { assertEquals(400, e.status) }
    }

    @Test fun authorityVariants() {
        assertEquals("a.com" to 443, HttpRequestParser.parseAuthority("a.com:443", null))
        assertEquals("::1" to 8080, HttpRequestParser.parseAuthority("[::1]:8080", null))
        assertEquals("a.com" to 80, HttpRequestParser.parseAuthority("a.com", 80))
    }

    @Test fun authorityRejectsGarbage() {
        for (bad in listOf("a.com:0", "a.com:99999", ":80", "[::1")) {
            try { HttpRequestParser.parseAuthority(bad, null); fail(bad) } catch (_: ProxyException) {}
        }
    }

    @Test fun absoluteUriIsSplit() {
        val (h, p, path) = HttpRequestParser.parseAbsoluteHttp("http://user@example.com:8080/a?b=1")
        assertEquals("example.com", h); assertEquals(8080, p); assertEquals("/a?b=1", path)
    }

    @Test fun destinationPolicyBlocksPrivateRanges() {
        for (ip in listOf("127.0.0.1", "10.1.2.3", "192.168.1.1", "172.16.0.5", "169.254.1.1", "::1", "fd00::1")) {
            assertFalse(ip, isPublicDestination(InetAddress.getByName(ip)))
        }
        assertTrue(isPublicDestination(InetAddress.getByName("8.8.8.8")))
    }
}
