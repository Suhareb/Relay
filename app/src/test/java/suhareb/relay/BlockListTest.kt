package suhareb.relay

import suhareb.relay.core.adblock.BlockList
import suhareb.relay.core.adblock.BlockListParser
import suhareb.relay.core.adblock.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockListTest {
    private fun list(vararg lines: String, allow: List<String> = emptyList()) =
        BlockList(BlockListParser.parse(lines.asSequence()), BlockListParser.parse(allow.asSequence()))

    @Test fun parsesHostsPlainAndAdGuardFormats() {
        assertEquals("ads.example.com", BlockListParser.extractDomain("0.0.0.0 ads.example.com"))
        assertEquals("tracker.example.org", BlockListParser.extractDomain("127.0.0.1\ttracker.example.org # comment"))
        assertEquals("plain.example.net", BlockListParser.extractDomain("plain.example.net"))
        assertEquals("rule.example.io", BlockListParser.extractDomain("||rule.example.io^\$third-party"))
        assertEquals("wild.example.com", BlockListParser.extractDomain("*.wild.example.com"))
        assertNull(BlockListParser.extractDomain("# comment"))
        assertNull(BlockListParser.extractDomain("0.0.0.0 localhost"))
        assertNull(BlockListParser.extractDomain("@@||allowed.example.com^"))
        assertNull(BlockListParser.extractDomain("0.0.0.0 0.0.0.0"))
    }

    @Test fun blocksDomainAndSubdomainsButNotParentsOrTlds() {
        val l = list("ads.example.com", "tracker.net")
        assertTrue(l.isBlocked("ads.example.com"))
        assertTrue(l.isBlocked("deep.sub.ADS.example.com."))
        assertTrue(l.isBlocked("x.tracker.net"))
        assertFalse(l.isBlocked("example.com"))
        assertFalse(l.isBlocked("net"))
        assertFalse(l.isBlocked("notads.example.com"))
    }

    @Test fun allowListWins() {
        val l = list("example.com", allow = listOf("good.example.com"))
        assertTrue(l.isBlocked("ads.example.com"))
        assertFalse(l.isBlocked("good.example.com"))
        assertFalse(l.isBlocked("cdn.good.example.com"))
    }

    private fun query(name: String, type: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in name.split('.')) { out.write(label.length); out.write(label.toByteArray()) }
        out.write(0); out.write(type shr 8); out.write(type and 0xff); out.write(0); out.write(1)
        return out.toByteArray()
    }

    @Test fun dnsQuestionAndBlockedAnswers() {
        val q = query("Ads.Example.com", 1)
        val parsed = Dns.parseQuestion(q)!!
        assertEquals("ads.example.com", parsed.name)
        assertEquals(1, parsed.type)
        val a = Dns.blockedResponse(q, parsed)
        assertEquals(0x12, a[0].toInt()); assertEquals(0x34, a[1].toInt())
        assertEquals(0x80, a[2].toInt() and 0x80)           // is a response
        assertEquals(0, a[3].toInt() and 0x0f)               // NOERROR
        assertEquals(1, a[7].toInt())                        // one answer
        assertEquals(q.size + 16, a.size)                    // pointer+type+class+ttl+len(12) + 4 bytes address
        assertTrue(a.takeLast(4).all { it.toInt() == 0 })    // 0.0.0.0

        val aaaa = Dns.blockedResponse(query("x.example.com", 28), Dns.parseQuestion(query("x.example.com", 28))!!)
        assertEquals(1, aaaa[7].toInt())
        val txt = Dns.blockedResponse(query("x.example.com", 16), Dns.parseQuestion(query("x.example.com", 16))!!)
        assertEquals(0, txt[7].toInt())                      // empty answer for other types
    }

    @Test fun dnsRejectsGarbageAndResponses() {
        assertNull(Dns.parseQuestion(ByteArray(5)))
        val q = query("a.example.com", 1)
        q[2] = 0x81.toByte() // QR bit set
        assertNull(Dns.parseQuestion(q))
    }
}
