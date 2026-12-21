package suhareb.relay.domain

import android.net.Network

enum class ConnectionMode(val label: String) {
    WIFI_REPEATER("Wi-Fi repeater"),
    MOBILE_DATA("Mobile data")
}

enum class DownstreamType(val label: String, val description: String) {
    AUTO(
        "Automatic",
        "Picks the best method your phone supports: Wi-Fi Direct, then a local-only hotspot, then the system hotspot. Recommended."
    ),
    WIFI_DIRECT(
        "Wi-Fi Direct",
        "Creates a private Wi-Fi group for your devices. Works next to a normal Wi-Fi connection on most phones. Recommended."
    ),
    LOCAL_ONLY_HOTSPOT(
        "Local-only hotspot",
        "Android's LocalOnlyHotspot. It has no internet of its own: clients reach the internet only through Relay's proxy. In repeater mode it needs a phone that can run a hotspot and Wi-Fi at the same time."
    ),
    SYSTEM_HOTSPOT(
        "System hotspot",
        "You switch on Android's own hotspot (or USB / Bluetooth tethering). Android does not let apps do that, so Relay only adds its proxy on top."
    )
}

enum class SharingStatus { OFF, STARTING, ACTIVE, ERROR }
enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class SpeedUnit(val label: String) { AUTO("Auto"), KB_S("KB/s"), MB_S("MB/s") }

data class DownstreamNetwork(
    val type: DownstreamType,
    val ssid: String?,
    val password: String?,
    val security: String,
    val hostAddress: String?,
    val note: String? = null
)

data class SharingState(
    val status: SharingStatus = SharingStatus.OFF,
    val mode: ConnectionMode = ConnectionMode.WIFI_REPEATER,
    val downstream: DownstreamNetwork? = null,
    val proxyPort: Int = 8282,
    val startedAtMillis: Long = 0L,
    val error: String? = null,
    val warnings: List<String> = emptyList()
) {
    val isRunning: Boolean get() = status == SharingStatus.STARTING || status == SharingStatus.ACTIVE
}

data class TrafficSample(val timeMillis: Long, val downBps: Long, val upBps: Long)
data class TrafficTotals(val down: Long = 0L, val up: Long = 0L)

/** A device that has used Relay's proxy. Android does not expose DHCP/ARP tables to apps. */
data class ClientInfo(
    val ip: String,
    val firstSeenMillis: Long,
    val lastSeenMillis: Long,
    val downBytes: Long,
    val upBytes: Long,
    val activeConnections: Int,
    val blocked: Boolean,
    val heartbeatAtMillis: Long = 0L,
    val byeAtMillis: Long = 0L
) {
    /** Relay phones send heartbeats, so they are tracked precisely; other devices are judged by recent activity. */
    fun isActive(nowMillis: Long): Boolean =
        if (heartbeatAtMillis > 0) byeAtMillis < heartbeatAtMillis && nowMillis - heartbeatAtMillis < 15_000L
        else activeConnections > 0 || nowMillis - lastSeenMillis < 30_000L
}

data class UpstreamState(
    val available: Boolean = false,
    val label: String = "Not connected",
    val rssiDbm: Int? = null,
    val viaVpn: Boolean = false,
    val network: Network? = null
)

data class SessionRecord(
    val startMillis: Long,
    val durationSec: Long,
    val down: Long,
    val up: Long,
    val mode: ConnectionMode
)

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val accentIndex: Int = -1,
    val mode: ConnectionMode = ConnectionMode.WIFI_REPEATER,
    val downstream: DownstreamType = DownstreamType.AUTO,
    val proxyPort: Int = 8282,
    val autoChecks: Boolean = false,
    val sessionTimeoutMin: Int = 0,
    val notifications: Boolean = true,
    val showPassword: Boolean = false,
    val confirmStop: Boolean = true,
    val routeThroughVpn: Boolean = false,
    val speedUnit: SpeedUnit = SpeedUnit.AUTO,
    val saveHistory: Boolean = true,
    val autoConnect: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val serverAdBlock: Boolean = false,
    val receiverAdBlock: AdBlockMode = AdBlockMode.OFF,
    val adListUrl: String = DEFAULT_AD_LIST_URL
)

const val DEFAULT_AD_LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"

/** How the receiving phone\u2019s VPN blocks ads: off, use the sharing phone\u2019s blocking when it has it (else its own), or always its own. */
enum class AdBlockMode { OFF, AUTO, LOCAL }

/** A Relay Wi-Fi the receiver joined once; the password is stored encrypted. */
data class SavedNetwork(val ssid: String, val password: String?, val host: String?, val port: Int?)
