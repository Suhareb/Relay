package suhareb.relay

import suhareb.relay.core.util.WifiQr
import suhareb.relay.core.util.formatBytes
import suhareb.relay.core.util.formatDuration
import suhareb.relay.core.util.formatSpeed
import suhareb.relay.data.HistoryRepository
import suhareb.relay.domain.ConnectionMode
import suhareb.relay.domain.SpeedUnit
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Locale

class FormatTest {
    @Before fun locale() = Locale.setDefault(Locale.US)

    @Test fun bytes() {
        assertEquals("512 B", formatBytes(512))
        assertEquals("1.5 KB", formatBytes(1536))
        assertEquals("2.0 MB", formatBytes(2L * 1024 * 1024))
        assertEquals("1.50 GB", formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test fun speeds() {
        assertEquals("900 B/s", formatSpeed(900))
        assertEquals("100 KB/s", formatSpeed(100 * 1024))
        assertEquals("1.50 MB/s", formatSpeed(1536L * 1024))
        assertEquals("2048 KB/s", formatSpeed(2L * 1024 * 1024, SpeedUnit.KB_S))
        assertEquals("0.50 MB/s", formatSpeed(512L * 1024, SpeedUnit.MB_S))
    }

    @Test fun duration() {
        assertEquals("00:18:42", formatDuration(18 * 60 + 42))
        assertEquals("01:00:00", formatDuration(3600))
        assertEquals("00:00:00", formatDuration(-5))
    }

    @Test fun wifiQrEscapesSpecialCharacters() {
        assertEquals("WIFI:T:WPA;S:My\\;Net;P:pa\\:ss\\\\w;;", WifiQr.payload("My;Net", "pa:ss\\w"))
        assertEquals("WIFI:T:nopass;S:Open;;", WifiQr.payload("Open", null))
    }

    @Test fun historyParsingSkipsCorruptLines() {
        val list = HistoryRepository.parse("1|2|3|4|WIFI_REPEATER\ngarbage\n5|6|7|8|NOPE")
        assertEquals(1, list.size)
        assertEquals(ConnectionMode.WIFI_REPEATER, list[0].mode)
    }
}
