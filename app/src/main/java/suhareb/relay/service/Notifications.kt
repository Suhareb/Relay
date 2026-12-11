package suhareb.relay.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import suhareb.relay.MainActivity

object Notifications {
    private const val CHANNEL_SHARING = "sharing"
    private const val CHANNEL_ALERTS = "alerts"
    const val ID_FOREGROUND = 1
    private const val ID_ALERT = 2

    private fun icon(context: Context): Int =
        context.resources.getIdentifier("ic_stat_relay", "drawable", context.packageName)
            .takeIf { it != 0 } ?: context.applicationInfo.icon

    fun ensureChannels(context: Context) {
        val nm = NotificationManagerCompat.from(context)
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_SHARING, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("Sharing status").build()
        )
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ALERTS, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName("Connection alerts").build()
        )
    }

    fun foreground(context: Context): Notification {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            context, 1,
            Intent(context, SharingService::class.java).setAction(SharingService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL_SHARING)
            .setSmallIcon(icon(context))
            .setContentTitle("Relay is sharing your connection")
            .setContentText("Tap to open. Only devices on your sharing network can use it.")
            .setContentIntent(open)
            .addAction(0, "Stop sharing", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun alert(context: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(icon(context))
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(ID_ALERT, n)
    }
}
