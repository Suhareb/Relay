package suhareb.relay.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import suhareb.relay.RelayApp
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import suhareb.relay.domain.TrafficSample

/**
 * Receiver side: tunnels every app on this phone through another phone's Relay proxy.
 * Only TCP and DNS can be carried (see [TunEngine]). The tunnel is torn down as soon as the
 * sharing phone stops answering or its Wi-Fi disappears.
 */
class RelayVpnService : VpnService() {
    private class UserCancelled : Exception()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var engine: TunEngine? = null
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var pendingFailure: String? = null
    @Volatile private var cancelled = false
    private var worker: Thread? = null

    override fun onCreate() {
        super.onCreate()
        current = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            requestStop()
            return START_NOT_STICKY
        }
        if (worker?.isAlive == true) return START_NOT_STICKY
        val host = intent?.getStringExtra(EXTRA_HOST).orEmpty()
        val port = intent?.getIntExtra(EXTRA_PORT, 8282) ?: 8282
        cancelled = false
        pendingFailure = null
        ClientVpn.status.value = ClientVpnStatus(ClientVpnState.CONNECTING, host, port)
        worker = Thread({ runTunnel(host, port) }, "relay-vpn").also { it.start() }
        return START_NOT_STICKY
    }

    fun requestStop() {
        cancelled = true
        engine?.stop()
        if (worker?.isAlive != true) stopSelf()
    }

    private fun runTunnel(host: String, port: Int) {
        var failure: String? = null
        var statsJob: Job? = null
        var monitorJob: Job? = null
        var adJob: Job? = null
        var wifiCallback: ConnectivityManager.NetworkCallback? = null
        var newSocketRef: (() -> Socket)? = null
        val cm = getSystemService(ConnectivityManager::class.java)
        try {
            val hostAddr = InetAddress.getByName(host)
            val wifi = JoinedNetwork.network ?: findWifiNetwork(hostAddr)
                ?: throw IOException("This phone isn\u2019t connected to the sharing Wi-Fi network.")
            val newSocket = { wifi.socketFactory.createSocket() }
            newSocketRef = newSocket

            // Prove the proxy and its internet connection work before touching the system VPN.
            try {
                openProxyTunnel(newSocket, host, port, "1.1.1.1", 443).close()
            } catch (e: IOException) {
                throw IOException("Couldn\u2019t reach the Relay proxy at $host:$port. Make sure the other phone is sharing and you are on its Wi-Fi.")
            }
            if (cancelled) throw UserCancelled()

            val builder = Builder()
                .setSession("Relay")
                .setMtu(1500)
                .addAddress("10.8.0.2", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("1.1.1.1")
                .setBlocking(true)
            builder.addDisallowedApplication(packageName) // Relay's own proxy connections must not loop into the tunnel
            val pfd = builder.establish() ?: throw IOException("Android did not allow the VPN. Try again.")
            tun = pfd
            setUnderlyingNetworks(arrayOf(wifi))

            // UDP (voice chat, games, QUIC) goes to the host's UDP relay, bound to the same Wi-Fi network.
            val udpSocket = try {
                DatagramSocket().also { wifi.bindSocket(it) }
            } catch (_: IOException) {
                null
            }
            val container = (application as RelayApp).container
            val firstPing = try {
                relayRequest(newSocket, host, port, "/__relay/ping", 3000)
            } catch (_: IOException) {
                ""
            }
            val eng = TunEngine(
                FileInputStream(pfd.fileDescriptor), FileOutputStream(pfd.fileDescriptor), host, port, newSocket, udpSocket,
                container.adBlocker
            )
            eng.hostAdBlock = firstPing.contains("adblock=1")
            eng.adMode = runBlocking { container.settings.current() }.receiverAdBlock
            adJob = scope.launch { container.settings.settings.map { it.receiverAdBlock }.collect { eng.adMode = it } }
            engine = eng
            val startedAt = System.currentTimeMillis()
            ClientVpn.status.value = ClientVpnStatus(ClientVpnState.CONNECTED, host, port, null, 0, 0, 0, startedAt)

            ClientVpn.samples.value = emptyList()
            statsJob = scope.launch {
                var lastDown = 0L
                var lastUp = 0L
                var lastAt = SystemClock.elapsedRealtime()
                while (true) {
                    delay(1000)
                    val now = SystemClock.elapsedRealtime()
                    val dt = (now - lastAt).coerceAtLeast(1)
                    val down = eng.totalDown.get()
                    val up = eng.totalUp.get()
                    val sample = TrafficSample(System.currentTimeMillis(), (down - lastDown) * 1000 / dt, (up - lastUp) * 1000 / dt)
                    lastDown = down; lastUp = up; lastAt = now
                    ClientVpn.samples.update { (it + sample).takeLast(600) }
                    ClientVpn.status.value = ClientVpn.status.value.copy(
                        downBytes = down, upBytes = up, activeFlows = eng.activeFlows, blocked = eng.blockedCount.get()
                    )
                }
            }

            // Heartbeat: also tells the host phone that this device is present. Three misses = host is gone.
            monitorJob = scope.launch(Dispatchers.IO) {
                var misses = 0
                var lastTraffic = -1L
                while (isActive) {
                    delay(5000)
                    // Heavy downloads can make a ping slow; real traffic through the tunnel proves the host is alive.
                    val traffic = eng.totalDown.get() + eng.totalUp.get()
                    val busy = traffic != lastTraffic
                    lastTraffic = traffic
                    val alive = try {
                        val reply = relayRequest(newSocket, host, port, "/__relay/ping", 6000)
                        eng.hostAdBlock = reply.contains("adblock=1")
                        true
                    } catch (e: IOException) {
                        false
                    }
                    if (alive || busy) misses = 0
                    else if (++misses >= 4) {
                        pendingFailure = "The sharing phone disconnected."
                        eng.stop()
                        break
                    }
                }
            }

            // Wi-Fi joined from Android's settings: react immediately when it drops.
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    if (network == wifi) {
                        pendingFailure = "The sharing Wi-Fi network disconnected."
                        eng.stop()
                    }
                }
            }
            wifiCallback = callback
            try {
                cm.registerNetworkCallback(
                    NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback
                )
            } catch (_: Exception) {
                wifiCallback = null
            }

            eng.run() // blocks until disconnected
        } catch (e: UserCancelled) {
            failure = null
        } catch (e: IOException) {
            failure = e.message ?: "Connection failed."
        } catch (e: Exception) {
            failure = "Unexpected error (${e.javaClass.simpleName})."
        } finally {
            val reason = failure ?: pendingFailure
            statsJob?.cancel()
            monitorJob?.cancel()
            adJob?.cancel()
            wifiCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
            if (reason == null) {
                // clean disconnect: tell the host right away so its device list updates
                newSocketRef?.let { ns -> try { relayRequest(ns, host, port, "/__relay/bye", 1000) } catch (_: IOException) {} }
            }
            engine?.stop()
            engine = null
            try { tun?.close() } catch (_: IOException) {}
            tun = null
            ClientVpn.status.value =
                if (reason != null) ClientVpnStatus(ClientVpnState.ERROR, host, port, reason)
                else ClientVpnStatus(ClientVpnState.IDLE, host, port)
            stopSelf()
        }
    }

    @Suppress("DEPRECATION")
    private fun findWifiNetwork(host: InetAddress): Network? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val wifis = cm.allNetworks.filter { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            } == true
        }
        return wifis.firstOrNull { n ->
            cm.getLinkProperties(n)?.routes?.any { it.matches(host) && !it.isDefaultRoute } == true
        } ?: wifis.firstOrNull()
    }

    override fun onRevoke() {
        engine?.stop()
        super.onRevoke()
    }

    /** Swiping Relay away from recents must not leave a VPN behind. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        requestStop()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        cancelled = true
        engine?.stop()
        scope.cancel()
        if (current === this) current = null
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "suhareb.relay.action.VPN_STOP"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"

        @Volatile private var current: RelayVpnService? = null

        /** Returns false if Android would not let us start the service right now (app in background). */
        fun start(context: Context, host: String, port: Int): Boolean = try {
            context.startService(
                Intent(context, RelayVpnService::class.java).putExtra(EXTRA_HOST, host).putExtra(EXTRA_PORT, port)
            )
            true
        } catch (e: Exception) {
            false
        }

        fun stop(@Suppress("UNUSED_PARAMETER") context: Context) {
            current?.requestStop()
        }
    }
}
