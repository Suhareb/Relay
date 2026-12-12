package suhareb.relay.core.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import suhareb.relay.domain.DownstreamNetwork
import suhareb.relay.domain.DownstreamType
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class DownstreamException(message: String) : Exception(message)

/** Creates the network that client devices join. Only public Android APIs are used. */
interface DownstreamProvider {
    suspend fun start(): DownstreamNetwork
    fun stop()
}

object PasswordGenerator {
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    fun generate(length: Int = 12): String {
        val rnd = SecureRandom()
        return buildString { repeat(length) { append(ALPHABET[rnd.nextInt(ALPHABET.length)]) } }
    }
}

private fun <T> CancellableContinuation<T>.safeResume(value: T) {
    if (isActive) resume(value)
}

private fun <T> CancellableContinuation<T>.safeFail(e: Throwable) {
    if (isActive) resumeWithException(e)
}

internal fun findInterfaceAddress(prefixes: List<String>, exclude: Set<String> = setOf("wlan0")): Inet4Address? {
    val ifaces = try {
        NetworkInterface.getNetworkInterfaces()?.toList()
    } catch (e: java.net.SocketException) {
        null
    } ?: return null
    return ifaces
        .filter { iface ->
            iface.name !in exclude && prefixes.any { iface.name.startsWith(it) } &&
                runCatching { iface.isUp }.getOrDefault(false)
        }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }
}

internal suspend fun awaitInterfaceAddress(prefixes: List<String>, timeoutMs: Long): Inet4Address? {
    val deadline = SystemClock.elapsedRealtime() + timeoutMs
    while (true) {
        findInterfaceAddress(prefixes)?.let { return it }
        if (SystemClock.elapsedRealtime() >= deadline) return null
        delay(300)
    }
}

/** Wi-Fi Direct group owner. Clients see a normal WPA2 Wi-Fi network named DIRECT-xx-... */
@SuppressLint("MissingPermission")
class WifiDirectProvider(private val context: Context, private val password: String? = null) : DownstreamProvider {
    private val manager = context.getSystemService(WifiP2pManager::class.java)
    private var channel: WifiP2pManager.Channel? = null

    override suspend fun start(): DownstreamNetwork {
        val m = manager ?: throw DownstreamException("Wi-Fi Direct is not available on this device.")
        val ch = m.initialize(context, Looper.getMainLooper(), null)
            ?: throw DownstreamException("Could not open Wi-Fi Direct.")
        channel = ch

        // Clear any group left over from a previous session (failure here is fine).
        suspendCancellableCoroutine<Unit> { cont ->
            m.removeGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = cont.safeResume(Unit)
                override fun onFailure(reason: Int) = cont.safeResume(Unit)
            })
        }
        delay(400)

        val listener = { cont: CancellableContinuation<Unit> ->
            object : WifiP2pManager.ActionListener {
                override fun onSuccess() = cont.safeResume(Unit)
                override fun onFailure(reason: Int) = cont.safeFail(DownstreamException(reasonText(reason)))
            }
        }
        suspendCancellableCoroutine<Unit> { cont ->
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val config = WifiP2pConfig.Builder()
                        .setNetworkName(SSID)
                        .setPassphrase(password ?: PasswordGenerator.generate())
                        .enablePersistentMode(false)
                        .build()
                    m.createGroup(ch, config, listener(cont))
                } else {
                    m.createGroup(ch, listener(cont))
                }
            } catch (e: SecurityException) {
                cont.safeFail(DownstreamException("Android denied the permission needed to create a Wi-Fi network."))
            }
        }

        var group: WifiP2pGroup? = null
        for (attempt in 0 until 12) {
            group = suspendCancellableCoroutine { cont ->
                try {
                    m.requestGroupInfo(ch) { g -> cont.safeResume(g) }
                } catch (e: SecurityException) {
                    cont.safeResume(null)
                }
            }
            val found = group
            if (found?.networkName != null && found.passphrase != null) break
            delay(500)
        }
        val g = group
        if (g == null || g.networkName == null || g.passphrase == null) {
            stop()
            throw DownstreamException("Wi-Fi Direct started but Android did not report the network details. Try again.")
        }
        val host = awaitInterfaceAddress(listOf("p2p"), 6_000)?.hostAddress
        if (host == null) {
            stop()
            throw DownstreamException("Could not find the Wi-Fi Direct network interface.")
        }
        return DownstreamNetwork(
            DownstreamType.WIFI_DIRECT, g.networkName, g.passphrase, "WPA2-PSK", host,
            "Android always names Wi-Fi Direct networks DIRECT-xx-..."
        )
    }

    companion object {
        const val SSID = "DIRECT-rl-Relay"

        /**
         * A Wi-Fi Direct group outlives the app when it is force-stopped. Call this when Relay starts
         * and is not sharing: it removes a leftover Relay group (and only a Relay group).
         */
        @SuppressLint("MissingPermission")
        fun cleanupStaleGroup(context: Context) {
            if (Build.VERSION.SDK_INT < 29) return
            try {
                val m = context.getSystemService(WifiP2pManager::class.java) ?: return
                val ch = m.initialize(context, Looper.getMainLooper(), null) ?: return
                val done = { if (Build.VERSION.SDK_INT >= 27) runCatching { ch.close() } }
                m.requestGroupInfo(ch) { group ->
                    if (group != null && group.networkName == SSID) {
                        m.removeGroup(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() { done() }
                            override fun onFailure(reason: Int) { done() }
                        })
                    } else done()
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun stop() {
        val m = manager ?: return
        val ch = channel ?: return
        runCatching { m.removeGroup(ch, null) }
        if (Build.VERSION.SDK_INT >= 27) runCatching { ch.close() }
        channel = null
    }

    private fun reasonText(reason: Int) = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "This device does not support Wi-Fi Direct."
        WifiP2pManager.BUSY -> "Wi-Fi Direct is busy. Turn Wi-Fi off and on, then try again."
        else -> "Wi-Fi Direct reported an error (code $reason). Make sure Wi-Fi is on."
    }
}

/** Android's LocalOnlyHotspot. No internet of its own; clients rely on the Relay proxy. */
@SuppressLint("MissingPermission")
class LocalOnlyHotspotProvider(private val context: Context) : DownstreamProvider {
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    @Suppress("DEPRECATION")
    override suspend fun start(): DownstreamNetwork {
        val wm = wifi ?: throw DownstreamException("Wi-Fi is not available on this device.")
        val res = suspendCancellableCoroutine<WifiManager.LocalOnlyHotspotReservation> { cont ->
            try {
                wm.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) {
                        if (cont.isActive) cont.resume(r) else r.close()
                    }

                    override fun onFailed(reason: Int) = cont.safeFail(DownstreamException(failText(reason)))
                }, Handler(Looper.getMainLooper()))
            } catch (e: SecurityException) {
                cont.safeFail(DownstreamException("Android denied the permission needed to create a hotspot."))
            } catch (e: IllegalStateException) {
                cont.safeFail(DownstreamException("A hotspot is already running. Turn it off and try again."))
            }
        }
        reservation = res
        val ssid: String?
        val password: String?
        if (Build.VERSION.SDK_INT >= 30) {
            val c = res.softApConfiguration
            ssid = c.ssid
            password = c.passphrase
        } else {
            val c = res.wifiConfiguration
            ssid = c?.SSID?.trim('"')
            password = c?.preSharedKey?.trim('"')
        }
        val host = awaitInterfaceAddress(listOf("ap", "swlan", "wlan1", "wlan2"), 6_000)?.hostAddress
        if (host == null) {
            stop()
            throw DownstreamException("The hotspot started but its network interface was not found.")
        }
        return DownstreamNetwork(
            DownstreamType.LOCAL_ONLY_HOTSPOT, ssid, password,
            if (password.isNullOrEmpty()) "Open" else "WPA2-PSK", host,
            "Local-only hotspot: devices have no internet except through the Relay proxy."
        )
    }

    override fun stop() {
        runCatching { reservation?.close() }
        reservation = null
    }

    private fun failText(reason: Int) = when (reason) {
        WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL -> "No Wi-Fi channel available for a hotspot right now."
        WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE ->
            "Your phone cannot run a hotspot in its current Wi-Fi mode. Try Wi-Fi Direct."
        WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED -> "Tethering is disabled on this device."
        else -> "Android could not start the local-only hotspot (code $reason)."
    }
}

/** The user turns on the system hotspot / USB / Bluetooth tethering; Relay finds it and binds the proxy there. */
class SystemHotspotProvider : DownstreamProvider {
    override suspend fun start(): DownstreamNetwork {
        val addr = awaitInterfaceAddress(listOf("ap", "swlan", "wlan1", "rndis", "bt-pan", "usb", "p2p"), 2_000)
            ?: throw DownstreamException(
                "No active hotspot found. Turn on your phone's hotspot (or USB / Bluetooth tethering) first, then start sharing."
            )
        return DownstreamNetwork(
            DownstreamType.SYSTEM_HOTSPOT, null, null, "Managed by Android", addr.hostAddress,
            "The network name and password are in Android's hotspot settings."
        )
    }

    override fun stop() = Unit
}
