package suhareb.relay.core.network

import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.location.LocationManagerCompat
import suhareb.relay.core.permissions.PermissionHelper
import suhareb.relay.domain.ConnectionMode
import suhareb.relay.domain.DownstreamType

data class CapabilityIssue(
    val message: String,
    val blocking: Boolean,
    val needsPermission: Boolean = false
)

/** Checks what this particular phone can do before we try to start anything. */
class CapabilityChecker(context: Context) {
    private val appContext = context.applicationContext

    private fun hasWifiDirect() = appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)

    /** Sharing methods that can work on this phone right now, best first (used by "Automatic"). */
    fun usable(mode: ConnectionMode): List<DownstreamType> {
        val order = buildList {
            if (hasWifiDirect()) add(DownstreamType.WIFI_DIRECT)
            add(DownstreamType.LOCAL_ONLY_HOTSPOT)
            add(DownstreamType.SYSTEM_HOTSPOT)
        }
        return order.filter { t -> single(mode, t).none { it.blocking } }
    }

    fun check(mode: ConnectionMode, type: DownstreamType): List<CapabilityIssue> {
        val issues = mutableListOf<CapabilityIssue>()
        if (PermissionHelper.missingRequired(appContext, type).isNotEmpty()) {
            issues += CapabilityIssue(
                "Relay needs permission to create a nearby Wi-Fi network.", blocking = true, needsPermission = true
            )
        }
        if (type == DownstreamType.AUTO) {
            val best = usable(mode).firstOrNull() ?: DownstreamType.SYSTEM_HOTSPOT
            if (best == DownstreamType.SYSTEM_HOTSPOT) issues += single(mode, best)
        } else {
            issues += single(mode, type)
        }
        return issues
    }

    private fun single(mode: ConnectionMode, type: DownstreamType): List<CapabilityIssue> {
        val issues = mutableListOf<CapabilityIssue>()
        val wifi = appContext.getSystemService(WifiManager::class.java)
        when (type) {
            DownstreamType.AUTO -> Unit
            DownstreamType.WIFI_DIRECT -> {
                if (!hasWifiDirect()) {
                    issues += CapabilityIssue("This phone does not support Wi-Fi Direct. Try another sharing method.", true)
                }
                if (wifi?.isWifiEnabled != true) {
                    issues += CapabilityIssue("Turn on Wi-Fi. Wi-Fi Direct needs the Wi-Fi radio, even when sharing mobile data.", true)
                }
            }
            DownstreamType.LOCAL_ONLY_HOTSPOT -> {
                val lm = appContext.getSystemService(LocationManager::class.java)
                if (Build.VERSION.SDK_INT < 33 && lm != null && !LocationManagerCompat.isLocationEnabled(lm)) {
                    issues += CapabilityIssue("Turn on Location. Android requires it to start a hotspot on this version.", true)
                }
                if (mode == ConnectionMode.WIFI_REPEATER) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        if (wifi?.isStaApConcurrencySupported == false) {
                            issues += CapabilityIssue(
                                "This phone cannot run a hotspot while connected to Wi-Fi.", true
                            )
                        }
                    } else {
                        issues += CapabilityIssue(
                            "On this Android version a hotspot may disconnect the phone from Wi-Fi.", false
                        )
                    }
                }
            }
            DownstreamType.SYSTEM_HOTSPOT -> issues += CapabilityIssue(
                "Relay can\u2019t switch Android\u2019s hotspot on for you. Turn it on in system settings first, then start sharing.", false
            )
        }
        return issues
    }
}
