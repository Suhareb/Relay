package suhareb.relay.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress

/**
 * Receiver side: tunnels every app on this phone through another phone's Relay proxy.
 * Only TCP and DNS can be carried (see [TunEngine]).
 */
class RelayVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var engine: TunEngine? = null
    @Volatile private var tun: ParcelFileDescriptor? = null
    private var worker: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            engine?.stop()
            if (worker?.isAlive != true) stopSelf()
            return START_NOT_STICKY
        }
        if (worker?.isAlive == true) return START_NOT_STICKY
        val host = intent?.getStringExtra(EXTRA_HOST).orEmpty()
        val port = intent?.getIntExtra(EXTRA_PORT, 8282) ?: 8282
        ClientVpn.status.value = ClientVpnStatus(ClientVpnState.CONNECTING, host, port)
        worker = Thread({ runTunnel(host, port) }, "relay-vpn").also { it.start() }
        return START_NOT_STICKY
    }

    private fun runTunnel(host: String, port: Int) {
        var failure: String? = null
        var statsJob: Job? = null
        try {
            val hostAddr = InetAddress.getByName(host)
            val wifi = findWifiNetwork(hostAddr)
                ?: throw IOException("This phone isn\u2019t connected to the sharing Wi-Fi network.")
            val newSocket = { wifi.socketFactory.createSocket() }

            // Prove the proxy and its internet connection work before touching the system VPN.
            try {
                openProxyTunnel(newSocket, host, port, "1.1.1.1", 443).close()
            } catch (e: IOException) {
                throw IOException("Couldn\u2019t reach the Relay proxy at $host:$port. Make sure the other phone is sharing and you are on its Wi-Fi.")
            }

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

            val eng = TunEngine(FileInputStream(pfd.fileDescriptor), FileOutputStream(pfd.fileDescriptor), host, port, newSocket)
            engine = eng
            val startedAt = System.currentTimeMillis()
            ClientVpn.status.value = ClientVpnStatus(ClientVpnState.CONNECTED, host, port, null, 0, 0, 0, startedAt)
            statsJob = scope.launch {
                while (true) {
                    delay(1000)
                    ClientVpn.status.value = ClientVpn.status.value.copy(
                        downBytes = eng.totalDown.get(), upBytes = eng.totalUp.get(), activeFlows = eng.activeFlows
                    )
                }
            }
            eng.run() // blocks until disconnected
        } catch (e: IOException) {
            failure = e.message ?: "Connection failed."
        } catch (e: Exception) {
            failure = "Unexpected error (${e.javaClass.simpleName})."
        } finally {
            statsJob?.cancel()
            engine?.stop()
            engine = null
            try { tun?.close() } catch (_: IOException) {}
            tun = null
            ClientVpn.status.value =
                if (failure != null) ClientVpnStatus(ClientVpnState.ERROR, host, port, failure)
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

    override fun onDestroy() {
        engine?.stop()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "suhareb.relay.action.VPN_STOP"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"

        fun start(context: Context, host: String, port: Int) {
            context.startService(
                Intent(context, RelayVpnService::class.java).putExtra(EXTRA_HOST, host).putExtra(EXTRA_PORT, port)
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RelayVpnService::class.java).setAction(ACTION_STOP))
        }
    }
}
