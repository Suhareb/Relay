package suhareb.relay.vpn

import kotlinx.coroutines.flow.MutableStateFlow

enum class ClientVpnState { IDLE, CONNECTING, CONNECTED, ERROR }

data class ClientVpnStatus(
    val state: ClientVpnState = ClientVpnState.IDLE,
    val host: String = "",
    val port: Int = 0,
    val error: String? = null,
    val downBytes: Long = 0,
    val upBytes: Long = 0,
    val activeFlows: Int = 0,
    val startedAtMillis: Long = 0
)

/** Shared status of the receiver-side tunnel (written by [RelayVpnService], read by the UI). */
object ClientVpn {
    val status = MutableStateFlow(ClientVpnStatus())
}
