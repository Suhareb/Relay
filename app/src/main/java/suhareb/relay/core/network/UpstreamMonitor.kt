package suhareb.relay.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import suhareb.relay.domain.ConnectionMode
import suhareb.relay.domain.UpstreamState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Watches the connection Relay shares (the "upstream"). */
class UpstreamMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val cm = appContext.getSystemService(ConnectivityManager::class.java)
    private val wifi = appContext.getSystemService(WifiManager::class.java)

    /**
     * Emits the upstream network for [mode].
     * - [routeThroughVpn] = true follows the system default network, which is the VPN when one is active.
     * - [keepAlive] asks Android to keep mobile data connected (used while sharing).
     */
    fun observe(mode: ConnectionMode, routeThroughVpn: Boolean, keepAlive: Boolean): Flow<UpstreamState> =
        callbackFlow {
            var current: Network? = null
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    current = network
                    trySend(build(network, cm.getNetworkCapabilities(network)))
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (network == current) trySend(build(network, caps))
                }

                override fun onLost(network: Network) {
                    if (network == current) {
                        current = null
                        trySend(UpstreamState())
                    }
                }
            }
            trySend(UpstreamState())
            if (routeThroughVpn) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                val transport = if (mode == ConnectionMode.WIFI_REPEATER)
                    NetworkCapabilities.TRANSPORT_WIFI else NetworkCapabilities.TRANSPORT_CELLULAR
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .addTransportType(transport)
                    .build()
                if (transport == NetworkCapabilities.TRANSPORT_CELLULAR && keepAlive) {
                    cm.requestNetwork(request, callback)
                } else {
                    cm.registerNetworkCallback(request, callback)
                }
            }
            awaitClose { runCatching { cm.unregisterNetworkCallback(callback) } }
        }

    /** True while any VPN network exists. */
    fun vpnActive(): Flow<Boolean> = callbackFlow {
        val vpns = HashSet<Network>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { synchronized(vpns) { vpns += network; trySend(true) } }
            override fun onLost(network: Network) { synchronized(vpns) { vpns -= network; trySend(vpns.isNotEmpty()) } }
        }
        trySend(isVpnActive())
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        cm.registerNetworkCallback(request, callback)
        awaitClose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }

    fun isVpnActive(): Boolean = cm.allNetworks.any {
        cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    @Suppress("DEPRECATION")
    private fun build(network: Network, caps: NetworkCapabilities?): UpstreamState {
        val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val isCell = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val info = if (isWifi && !vpn) runCatching { wifi?.connectionInfo }.getOrNull() else null
        val ssid = info?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        val label = when {
            vpn -> "VPN"
            isWifi -> ssid ?: "Wi-Fi"
            isCell -> "Mobile data"
            else -> "Network"
        }
        val rssi = info?.rssi?.takeIf { it > -127 }
        return UpstreamState(true, label, rssi, vpn, network)
    }
}

/** Sends proxy traffic through whichever [Network] is currently the upstream. */
class NetworkUpstream(private val network: () -> Network?) : Upstream {
    override fun resolve(host: String): List<InetAddress> {
        val n = network() ?: throw IOException("Upstream network unavailable")
        return n.getAllByName(host).toList()
    }

    override fun newDatagramSocket(): DatagramSocket {
        val n = network() ?: throw IOException("Upstream network unavailable")
        val s = DatagramSocket()
        try {
            n.bindSocket(s)
        } catch (e: IOException) {
            s.close()
            throw e
        }
        return s
    }

    override fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket {
        val n = network() ?: throw IOException("Upstream network unavailable")
        val socket = n.socketFactory.createSocket()
        try {
            socket.connect(InetSocketAddress(address, port), timeoutMs)
        } catch (e: IOException) {
            socket.close()
            throw e
        }
        return socket
    }
}
