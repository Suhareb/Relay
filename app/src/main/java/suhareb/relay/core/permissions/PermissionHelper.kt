package suhareb.relay.core.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import suhareb.relay.domain.DownstreamType

object PermissionHelper {
    /** Everything we ask for in one dialog. Notifications are optional. */
    fun required(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES, Manifest.permission.POST_NOTIFICATIONS)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    /** Permissions without which the chosen method cannot work. */
    fun missingRequired(context: Context, type: DownstreamType): List<String> {
        if (type == DownstreamType.SYSTEM_HOTSPOT) return emptyList()
        return required()
            .filter { it != Manifest.permission.POST_NOTIFICATIONS }
            .filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
    }
}
