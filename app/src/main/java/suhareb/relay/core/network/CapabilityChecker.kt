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

    fun check(mode: ConnectionMode, type: DownstreamType): List<CapabilityIssue> {
        val issues = mutableListOf<CapabilityIssue>()
        val wifi = appContext.getSystemService(WifiManager::class.java)

        if (PermissionHelper.missingRequired(appContext, type).isNotEmpty()) {
            issues += CapabilityIssue(
                "Relay needs permission to create a nearby Wi-Fi network.", blocking = true, needsPermission = true
            )
        }
        when (type) {
            DownstreamType.WIFI_DIRECT -> {
                if (!appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)) {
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
                                "This phone cannot run a hotspot while connected to Wi-Fi. Use Wi-Fi Direct for repeater mode.", true
                            )
                        }
                    } else {
                        issues += CapabilityIssue(
                            "On this Android version a hotspot may disconnect the phone from Wi-Fi. Wi-Fi Direct is more reliable.", false
                        )
                    }
                }
            }
            DownstreamType.SYSTEM_HOTSPOT -> issues += CapabilityIssue(
                "Relay cannot switch Android's hotspot on for you. Turn it on in system settings first.", false
            )
        }
        return issues
    }
}
