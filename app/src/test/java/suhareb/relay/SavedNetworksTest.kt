package suhareb.relay

import suhareb.relay.data.SettingsRepository
import suhareb.relay.domain.SavedNetwork
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedNetworksTest {
    @Test fun roundTrip() {
        val list = listOf(
            SavedNetwork("DIRECT-rl-Relay", "pa ss;word", "192.168.49.1", 8282),
            SavedNetwork("Open net", null, null, null)
        )
        assertEquals(list, SettingsRepository.parseNetworks(SettingsRepository.serializeNetworks(list)))
    }

    @Test fun corruptLinesAreSkipped() {
        assertEquals(1, SettingsRepository.parseNetworks("garbage\nssid\u0001pw\u0001\u00018282").size)
    }
}
