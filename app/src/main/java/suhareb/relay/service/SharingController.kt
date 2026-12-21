package suhareb.relay.service

import android.content.Context
import android.content.Intent
import android.net.Network
import android.os.SystemClock
import androidx.core.content.ContextCompat
import suhareb.relay.core.adblock.AdBlocker
import suhareb.relay.core.network.CapabilityChecker
import suhareb.relay.core.network.DownstreamException
import suhareb.relay.core.network.DownstreamProvider
import suhareb.relay.core.network.LocalOnlyHotspotProvider
import suhareb.relay.core.network.NetworkUpstream
import suhareb.relay.core.network.ProxyServer
import suhareb.relay.core.network.SystemHotspotProvider
import suhareb.relay.core.network.UpstreamMonitor
import suhareb.relay.core.network.WifiDirectProvider
import suhareb.relay.data.HistoryRepository
import suhareb.relay.data.SettingsRepository
import suhareb.relay.domain.AppSettings
import suhareb.relay.domain.ClientInfo
import suhareb.relay.domain.ConnectionMode
import suhareb.relay.domain.DownstreamNetwork
import suhareb.relay.domain.DownstreamType
import suhareb.relay.domain.SessionRecord
import suhareb.relay.domain.SharingState
import suhareb.relay.domain.SharingStatus
import suhareb.relay.domain.TrafficSample
import suhareb.relay.domain.TrafficTotals
import suhareb.relay.domain.UpstreamState
import suhareb.relay.vpn.ClientVpn
import suhareb.relay.vpn.ClientVpnState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Owns one sharing session: upstream monitoring, the sharing network, the proxy and statistics.
 * Lives in the application scope so it survives screen rotation and navigation.
 */
class SharingController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsRepository,
    private val history: HistoryRepository,
    private val upstreamMonitor: UpstreamMonitor,
    private val capabilities: CapabilityChecker,
    private val adBlocker: AdBlocker
) {
    @Volatile private var serverAdBlock = false
    private val _adsBlocked = MutableStateFlow(0L)

    /** Ads and trackers blocked for devices using this phone in the current session. */
    val adsBlocked: StateFlow<Long> = _adsBlocked.asStateFlow()

    private val _state = MutableStateFlow(SharingState())
    val state: StateFlow<SharingState> = _state.asStateFlow()

    private val _upstream = MutableStateFlow(UpstreamState())
    val upstream: StateFlow<UpstreamState> = _upstream.asStateFlow()

    private val _samples = MutableStateFlow<List<TrafficSample>>(emptyList())
    val samples: StateFlow<List<TrafficSample>> = _samples.asStateFlow()

    private val _totals = MutableStateFlow(TrafficTotals())
    val totals: StateFlow<TrafficTotals> = _totals.asStateFlow()

    private val _clients = MutableStateFlow<List<ClientInfo>>(emptyList())
    val clients: StateFlow<List<ClientInfo>> = _clients.asStateFlow()

    private val _latency = MutableStateFlow<Int?>(null)
    val latencyMs: StateFlow<Int?> = _latency.asStateFlow()

    private val _interruptions = MutableStateFlow(0)
    val interruptions: StateFlow<Int> = _interruptions.asStateFlow()

    private val _proxyErrors = MutableStateFlow<List<String>>(emptyList())
    val proxyErrors: StateFlow<List<String>> = _proxyErrors.asStateFlow()

    @Volatile private var proxy: ProxyServer? = null
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { runSession() }
    }

    fun stop() {
        job?.cancel()
    }

    fun setClientBlocked(ip: String, blocked: Boolean) {
        val p = proxy ?: return
        p.registry.setBlocked(ip, blocked)
        _clients.value = p.registry.snapshot()
    }

    private suspend fun runSession() {
        val prefs = settings.current()
        _samples.value = emptyList()
        _totals.value = TrafficTotals()
        _clients.value = emptyList()
        _latency.value = null
        _interruptions.value = 0
        _proxyErrors.value = emptyList()
        _adsBlocked.value = 0
        _state.value = SharingState(SharingStatus.STARTING, prefs.mode, proxyPort = prefs.proxyPort)

        val savedPassword = settings.savedPassword.first()
        var fallbackNote: String? = null
        var provider: DownstreamProvider? = null
        var failure: String? = null
        var startedAt = 0L
        try {
            val receiving = ClientVpn.status.value.state
            if (receiving == ClientVpnState.CONNECTING || receiving == ClientVpnState.CONNECTED) {
                throw DownstreamException("This phone is receiving from another Relay. Disconnect it first.")
            }
            capabilities.check(prefs.mode, prefs.downstream).firstOrNull { it.blocking }
                ?.let { throw DownstreamException(it.message) }

            ContextCompat.startForegroundService(context, Intent(context, SharingService::class.java))

            coroutineScope {
                val upstreamState = MutableStateFlow(UpstreamState())
                launch {
                    upstreamMonitor.observe(prefs.mode, prefs.routeThroughVpn, keepAlive = true).collect {
                        upstreamState.value = it
                        _upstream.value = it
                    }
                }
                withTimeoutOrNull(10_000) { upstreamState.first { it.available } }
                    ?: throw DownstreamException(
                        if (prefs.mode == ConnectionMode.WIFI_REPEATER)
                            "No Wi-Fi internet connection. Connect this phone to Wi-Fi first."
                        else "No mobile data connection. Turn on mobile data and try again."
                    )

                val chain = if (prefs.downstream == DownstreamType.AUTO) capabilities.usable(prefs.mode) else listOf(prefs.downstream)
                var found: DownstreamNetwork? = null
                var lastError: DownstreamException? = null
                var firstFailure: String? = null
                for (type in chain) {
                    val p = createProvider(type, savedPassword)
                    provider = p
                    try {
                        found = p.start()
                        if (firstFailure != null) {
                            fallbackNote = "$firstFailure Relay used ${type.label} instead."
                        }
                        break
                    } catch (e: DownstreamException) {
                        lastError = e
                        p.stop()
                        provider = null
                        if (firstFailure == null) firstFailure = "${type.label} couldn\u2019t start (${e.message})"
                    }
                }
                val net = found ?: throw (lastError ?: DownstreamException("No sharing method is available on this phone."))

                val server = ProxyServer(
                    port = prefs.proxyPort,
                    upstream = NetworkUpstream { upstreamState.value.network },
                    bindAddress = net.hostAddress?.let { InetAddress.getByName(it) },
                    domainFilter = adBlocker,
                    adBlockEnabled = { serverAdBlock }
                )
                server.start()
                proxy = server

                startedAt = System.currentTimeMillis()
                _state.value = SharingState(
                    SharingStatus.ACTIVE, prefs.mode, net, prefs.proxyPort, startedAt, null,
                    buildWarnings(prefs, upstreamState.value, net, savedPassword, fallbackNote)
                )

                serverAdBlock = prefs.serverAdBlock
                launch { settings.settings.collect { serverAdBlock = it.serverAdBlock } }
                launch { sample(server) }
                if (prefs.autoChecks) launch { latencyLoop(upstreamState) }
                launch { watchUpstream(upstreamState, prefs) }
                if (prefs.sessionTimeoutMin > 0) {
                    launch {
                        delay(prefs.sessionTimeoutMin * 60_000L)
                        this@coroutineScope.cancel()
                    }
                }
                awaitCancellation()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = describe(e, prefs)
        } finally {
            val server = proxy
            proxy = null
            withContext(NonCancellable) {
                server?.let { _totals.value = TrafficTotals(it.totalDown.get(), it.totalUp.get()) }
                server?.stop()
                provider?.stop()
                if (startedAt > 0 && prefs.saveHistory) {
                    history.add(
                        SessionRecord(
                            startedAt, (System.currentTimeMillis() - startedAt) / 1000,
                            _totals.value.down, _totals.value.up, prefs.mode
                        )
                    )
                }
                _clients.value = emptyList()
                _state.value = SharingState(
                    if (failure != null) SharingStatus.ERROR else SharingStatus.OFF,
                    prefs.mode, proxyPort = prefs.proxyPort, error = failure
                )
                context.stopService(Intent(context, SharingService::class.java))
            }
        }
    }

    private fun createProvider(type: DownstreamType, password: String?): DownstreamProvider = when (type) {
        DownstreamType.AUTO -> error("Automatic is resolved before a provider is created")
        DownstreamType.WIFI_DIRECT -> WifiDirectProvider(context, password)
        DownstreamType.LOCAL_ONLY_HOTSPOT -> LocalOnlyHotspotProvider(context)
        DownstreamType.SYSTEM_HOTSPOT -> SystemHotspotProvider()
    }

    private fun buildWarnings(
        prefs: AppSettings, upstream: UpstreamState, net: DownstreamNetwork, savedPassword: String?, fallbackNote: String?
    ): List<String> {
        val warnings = mutableListOf<String>()
        fallbackNote?.let { warnings += it }
        if (savedPassword != null && net.type != DownstreamType.WIFI_DIRECT) {
            warnings += "Your saved password only works with Wi-Fi Direct. This network uses a password chosen by Android."
        }
        if (savedPassword != null && net.type == DownstreamType.WIFI_DIRECT && android.os.Build.VERSION.SDK_INT < 29) {
            warnings += "Android 9 and older can\u2019t use a custom Wi-Fi Direct password, so a random one was used."
        }
        val vpn = upstreamMonitor.isVpnActive()
        if (vpn && !prefs.routeThroughVpn) {
            warnings += "A VPN is active on this phone, but shared traffic does not use it. Turn on \"Route through VPN\" in Settings if you want it to."
        }
        if (prefs.routeThroughVpn && !upstream.viaVpn) {
            warnings += "\"Route through VPN\" is on, but no VPN is active. Shared traffic is not protected by a VPN."
        }
        if (prefs.routeThroughVpn && upstream.viaVpn) {
            warnings += "Traffic from apps that use Relay's proxy goes through your VPN. Apps that ignore the proxy are not routed by Relay at all."
        }
        net.note?.let { warnings += it }
        return warnings
    }

    private suspend fun sample(server: ProxyServer) {
        var lastDown = 0L
        var lastUp = 0L
        var lastAt = SystemClock.elapsedRealtime()
        while (true) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            val dt = (now - lastAt).coerceAtLeast(1)
            val down = server.totalDown.get()
            val up = server.totalUp.get()
            val sample = TrafficSample(System.currentTimeMillis(), (down - lastDown) * 1000 / dt, (up - lastUp) * 1000 / dt)
            lastDown = down; lastUp = up; lastAt = now
            _samples.update { (it + sample).takeLast(MAX_SAMPLES) }
            _totals.value = TrafficTotals(down, up)
            _clients.value = server.registry.snapshot()
            _proxyErrors.value = server.errors.value
            _adsBlocked.value = server.blocked.get()
        }
    }

    private suspend fun latencyLoop(upstream: StateFlow<UpstreamState>) {
        while (true) {
            val net = upstream.value.network
            _latency.value = if (net == null) null else measureLatency(net)
            delay(15_000)
        }
    }

    private suspend fun measureLatency(net: Network): Int? = withContext(Dispatchers.IO) {
        try {
            net.socketFactory.createSocket().use { socket ->
                val start = System.nanoTime()
                socket.connect(InetSocketAddress(InetAddress.getByName("1.1.1.1"), 443), 3000)
                ((System.nanoTime() - start) / 1_000_000).toInt()
            }
        } catch (e: IOException) {
            null
        }
    }

    private suspend fun watchUpstream(upstream: StateFlow<UpstreamState>, prefs: AppSettings) {
        var wasUp = true
        upstream.collect { s ->
            if (wasUp && !s.available) {
                _interruptions.update { it + 1 }
                _state.update { it.copy(warnings = (it.warnings + LOST).distinct()) }
                if (prefs.notifications) Notifications.alert(context, "Upstream connection lost", "Relay is waiting for it to return.")
            } else if (!wasUp && s.available) {
                _state.update { it.copy(warnings = it.warnings - LOST) }
            }
            wasUp = s.available
        }
    }

    private fun describe(e: Exception, prefs: AppSettings): String = when (e) {
        is DownstreamException -> e.message ?: "Could not start sharing."
        is BindException -> "Port ${prefs.proxyPort} is already in use. Choose another port in Settings."
        is SecurityException -> "Android denied a permission Relay needs."
        else -> "Unexpected error (${e.javaClass.simpleName})."
    }

    companion object {
        const val MAX_SAMPLES = 600
        const val LOST = "The upstream connection was lost. Sharing resumes automatically when it returns."
    }
}
