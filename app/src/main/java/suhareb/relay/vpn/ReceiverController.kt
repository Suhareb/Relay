package suhareb.relay.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import kotlinx.coroutines.flow.first
import suhareb.relay.core.util.JoinInfo
import suhareb.relay.domain.SavedNetwork
import suhareb.relay.data.SettingsRepository
import suhareb.relay.service.SharingController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.net.Inet4Address

/** The Wi-Fi network joined from inside Relay (via QR), used by the VPN service for its proxy sockets. */
object JoinedNetwork {
    @Volatile var network: Network? = null
}

/**
 * Receiver side coordination: joins the sharing Wi-Fi from inside the app, finds the Relay phone on it,
 * and starts the VPN automatically. Runs in the application scope.
 */
class ReceiverController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsRepository,
    private val sharing: SharingController
) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    /** Human-readable progress or problem, shown on the Receive screen. */
    val phase = MutableStateFlow<String?>(null)

    /** Set when Android's one-time VPN approval is still needed; the UI shows an "Allow" button. */
    val consentPending = MutableStateFlow<Pair<String, Int>?>(null)

    private var joinCallback: ConnectivityManager.NetworkCallback? = null
    private var watchCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var detectJob: Job? = null

    init {
        scope.launch {
            var previous = ClientVpnState.IDLE
            ClientVpn.status.collect { s ->
                val wasBusy = previous == ClientVpnState.CONNECTING || previous == ClientVpnState.CONNECTED
                if (wasBusy && (s.state == ClientVpnState.IDLE || s.state == ClientVpnState.ERROR)) {
                    releaseJoined()
                    phase.value = if (s.state == ClientVpnState.ERROR) s.error else null
                }
                if (s.state == ClientVpnState.CONNECTED) {
                    phase.value = null
                    consentPending.value = null
                }
                previous = s.state
            }
        }
    }

    private fun busy(): Boolean {
        val s = ClientVpn.status.value.state
        return s == ClientVpnState.CONNECTING || s == ClientVpnState.CONNECTED
    }

    /**
     * Looks for a Relay on the Wi-Fi network this phone is already connected to and connects if found.
     * Called when the app opens and every few seconds while Home is visible.
     */
    fun scanNow() {
        scope.launch {
            if (!settings.current().autoConnect || busy() || sharing.state.value.isRunning) return@launch
            if (detectJob?.isActive == true) return@launch
            currentWifi()?.let { detectAndConnect(it, null, null, silent = true) }
        }
    }

    private fun sharingConflict(): Boolean {
        if (!sharing.state.value.isRunning) return false
        phase.value = "Stop sharing before receiving from another Relay."
        return true
    }

    /** Joins the Wi-Fi described by [info] (if it names one), finds Relay on it and connects. */
    fun join(info: JoinInfo) {
        if (busy() || sharingConflict()) return
        detectJob?.cancel()
        consentPending.value = null
        val ssid = info.ssid
        if (ssid == null) {
            val wifi = currentWifi()
            if (wifi == null) phase.value = "Connect this phone to the sharing Wi-Fi first."
            else detectAndConnect(wifi, info.host, info.port, silent = false)
            return
        }
        if (Build.VERSION.SDK_INT < 29) {
            phase.value = "Joining Wi-Fi from inside the app needs Android 10 or newer. Join \u201C$ssid\u201D in Android\u2019s Wi-Fi settings and Relay will connect automatically."
            return
        }
        releaseJoined()
        phase.value = "Joining \u201C$ssid\u201D\u2026 Approve the Wi-Fi prompt if Android shows one."
        val spec = WifiNetworkSpecifier.Builder().setSsid(ssid).apply {
            if (!info.password.isNullOrEmpty()) setWpa2Passphrase(info.password)
        }.build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .setNetworkSpecifier(spec)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                JoinedNetwork.network = network
                remember(info)
                detectAndConnect(network, info.host, info.port, silent = false)
            }

            override fun onUnavailable() {
                phase.value = "Couldn\u2019t join \u201C$ssid\u201D. Check that the sharing phone is on and nearby."
                releaseJoined()
            }

            override fun onLost(network: Network) {
                if (JoinedNetwork.network == network) {
                    JoinedNetwork.network = null
                    detectJob?.cancel()
                    RelayVpnService.stop(context)
                    phase.value = "The Wi-Fi connection was lost."
                }
            }
        }
        joinCallback = callback
        try {
            cm.requestNetwork(request, callback, 60_000)
        } catch (e: Exception) {
            joinCallback = null
            phase.value = "Android refused the Wi-Fi request (${e.javaClass.simpleName}). Check Wi-Fi and permissions."
        }
    }

    /** One tap on a saved network: no QR code, no typing. */
    fun joinSaved(network: SavedNetwork) = join(JoinInfo(network.ssid, network.password, network.host, network.port))

    fun forget(ssid: String) {
        scope.launch {
            settings.savedNetworks.first().firstOrNull { it.ssid == ssid }?.let { suggest(it.ssid, it.password, add = false) }
            settings.forgetNetwork(ssid)
        }
    }

    /**
     * Stores the network (password encrypted) and registers it as a Wi-Fi suggestion, so Android itself
     * reconnects to it whenever it is in range. Android asks for a one-time approval of suggestions.
     */
    private fun remember(info: JoinInfo) {
        val ssid = info.ssid ?: return
        scope.launch {
            settings.saveNetwork(SavedNetwork(ssid, info.password, info.host, info.port))
            suggest(ssid, info.password, add = true)
        }
    }

    private fun suggest(ssid: String, password: String?, add: Boolean) {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val wifi = context.getSystemService(WifiManager::class.java) ?: return
            val suggestion = WifiNetworkSuggestion.Builder().setSsid(ssid).apply {
                if (!password.isNullOrEmpty()) setWpa2Passphrase(password)
            }.build()
            if (add) wifi.addNetworkSuggestions(listOf(suggestion)) else wifi.removeNetworkSuggestions(listOf(suggestion))
        } catch (_: Exception) {
        }
    }

    /** Manual address entry. */
    fun connectManually(host: String, port: Int) {
        if (busy() || sharingConflict()) return
        startVpn(host, port)
    }

    /** Called after the user approved Android's VPN dialog. */
    fun confirmConsent() {
        val pending = consentPending.value ?: return
        consentPending.value = null
        startVpn(pending.first, pending.second)
    }

    fun disconnect() {
        detectJob?.cancel()
        RelayVpnService.stop(context)
        releaseJoined()
        consentPending.value = null
        phase.value = null
    }

    /** Watches Wi-Fi networks that this phone joins by itself and connects when a Relay phone is found. */
    fun startWatching() {
        if (watchCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    delay(1500) // let DHCP finish so the gateway is known
                    detectAndConnect(network, null, null, silent = true)
                }
            }
        }
        watchCallback = callback
        try {
            cm.registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback
            )
        } catch (e: Exception) {
            watchCallback = null
        }
    }

    fun stopWatching() {
        watchCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        watchCallback = null
    }

    private fun detectAndConnect(network: Network, hintHost: String?, hintPort: Int?, silent: Boolean) {
        if (silent && detectJob?.isActive == true) return
        detectJob?.cancel()
        detectJob = scope.launch(Dispatchers.IO) {
            if (busy() || sharing.state.value.isRunning) return@launch
            if (!silent) phase.value = "Looking for Relay on this network\u2026"
            val ports = listOfNotNull(hintPort, settings.current().proxyPort, 8282).distinct()
            val newSocket = { network.socketFactory.createSocket() }
            var found: Pair<String, Int>? = null
            search@ for (attempt in 0 until 8) {
                val hosts = listOfNotNull(hintHost, gatewayOf(network)).distinct()
                for (h in hosts) for (p in ports) {
                    if (isRelayHost(newSocket, h, p)) { found = h to p; break@search }
                }
                delay(1000)
            }
            val target = found
            if (target == null) {
                if (!silent) phase.value = "No Relay found on this network. Is the other phone sharing?"
                return@launch
            }
            startVpn(target.first, target.second)
        }
    }

    private fun startVpn(host: String, port: Int) {
        if (VpnService.prepare(context) != null) {
            consentPending.value = host to port
            phase.value = "Relay found. Allow the VPN request to finish connecting."
            return
        }
        consentPending.value = null
        phase.value = "Connecting\u2026"
        if (!RelayVpnService.start(context, host, port)) {
            phase.value = "Open Relay to finish connecting."
        }
    }

    private fun releaseJoined() {
        joinCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        joinCallback = null
        JoinedNetwork.network = null
    }

    @Suppress("DEPRECATION")
    private fun currentWifi(): Network? = cm.allNetworks.firstOrNull { n ->
        cm.getNetworkCapabilities(n)?.let {
            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } == true
    }

    private fun gatewayOf(network: Network): String? {
        val lp = cm.getLinkProperties(network) ?: return null
        return lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            ?: lp.routes.firstOrNull { it.gateway is Inet4Address && it.gateway?.isAnyLocalAddress == false }
                ?.gateway?.hostAddress
    }
}
