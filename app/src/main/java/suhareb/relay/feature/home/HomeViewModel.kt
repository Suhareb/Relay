package suhareb.relay.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import suhareb.relay.AppContainer
import suhareb.relay.core.network.CapabilityIssue
import suhareb.relay.data.Keys
import suhareb.relay.domain.AppSettings
import suhareb.relay.domain.ClientInfo
import suhareb.relay.domain.ConnectionMode
import suhareb.relay.domain.SharingState
import suhareb.relay.domain.TrafficSample
import suhareb.relay.domain.TrafficTotals
import suhareb.relay.domain.UpstreamState
import suhareb.relay.vpn.ClientVpn
import suhareb.relay.vpn.ClientVpnState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUi(
    val sharing: SharingState = SharingState(),
    val upstream: UpstreamState = UpstreamState(),
    val samples: List<TrafficSample> = emptyList(),
    val totals: TrafficTotals = TrafficTotals(),
    val clients: List<ClientInfo> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val issues: List<CapabilityIssue> = emptyList(),
    val receiving: Boolean = false,
    val adsBlocked: Long = 0
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(private val c: AppContainer) : ViewModel() {
    private val refresh = MutableStateFlow(0)

    // While idle we only watch (no keep-alive), so the dashboard stays useful without holding mobile data up.
    private val idleUpstream = c.settings.settings
        .map { it.mode to it.routeThroughVpn }
        .distinctUntilChanged()
        .flatMapLatest { (mode, vpn) -> c.upstreamMonitor.observe(mode, vpn, keepAlive = false) }
        .onStart { emit(UpstreamState()) }

    private val live = combine(c.sharing.state, c.sharing.samples, c.sharing.totals, c.sharing.clients) { s, sm, t, cl ->
        HomeUi(sharing = s, samples = sm, totals = t, clients = cl)
    }

    val ui: StateFlow<HomeUi> = combine(
        combine(live, c.sharing.upstream, idleUpstream, c.settings.settings) { l, up, idle, settings ->
            l.copy(upstream = if (l.sharing.isRunning) up else idle, settings = settings)
        },
        ClientVpn.status, ClientVpn.samples, c.sharing.adsBlocked, refresh
    ) { base, cs, clientSamples, hostBlocked, _ ->
        val receiving = cs.state == ClientVpnState.CONNECTED
        base.copy(
            issues = c.capabilities.check(base.settings.mode, base.settings.downstream),
            receiving = receiving,
            samples = if (receiving) clientSamples else base.samples,
            adsBlocked = if (receiving) cs.blocked else hostBlocked
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUi())

    fun refresh() { refresh.value += 1 }
    fun start() = c.sharing.start()
    fun stop() = c.sharing.stop()

    fun setMode(mode: ConnectionMode) {
        viewModelScope.launch { c.settings.update { this[Keys.MODE] = mode.name } }
    }
}
