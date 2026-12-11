package suhareb.relay.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import suhareb.relay.RelayApp

/**
 * Keeps the process alive and visible while sharing. The actual work lives in
 * [SharingController], which is owned by the application, not by this service.
 */
class SharingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = Notifications.foreground(this)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(Notifications.ID_FOREGROUND, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(Notifications.ID_FOREGROUND, notification)
        }
        if (intent?.action == ACTION_STOP) (application as RelayApp).container.sharing.stop()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        (application as RelayApp).container.sharing.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "suhareb.relay.action.STOP"
    }
}
