package suhareb.relay

import suhareb.relay.core.util.RelayLink
import suhareb.relay.core.util.WifiQr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JoinInfoTest {
    @Test fun relayLinkRoundTrips() {
        val text = RelayLink.payload("DIRECT-rl-Relay", "pa ss&w=1", "192.168.49.1", 8282)
        val info = RelayLink.parse(text)!!
        assertEquals("DIRECT-rl-Relay", info.ssid)
        assertEquals("pa ss&w=1", info.password)
        assertEquals("192.168.49.1", info.host)
        assertEquals(8282, info.port)
    }

    @Test fun relayLinkWithoutNetwork() {
        val info = RelayLink.parse(RelayLink.payload(null, null, "192.168.43.1", 9000))!!
        assertNull(info.ssid)
        assertEquals(9000, info.port)
    }

    @Test fun parsesStandardWifiQr() {
        val info = RelayLink.parse(WifiQr.payload("My;Net", "pa:ss\\w"))!!
        assertEquals("My;Net", info.ssid)
        assertEquals("pa:ss\\w", info.password)
        assertNull(info.host)
    }

    @Test fun rejectsOtherContent() {
        assertNull(RelayLink.parse("https://example.com"))
        assertNull(RelayLink.parse("relay://join?n=1"))
    }
}
