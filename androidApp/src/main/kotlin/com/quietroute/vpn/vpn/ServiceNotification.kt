package com.quietroute.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.ServiceCompat
import com.quietroute.vpn.MainActivity
import com.quietroute.vpn.R

/** Keeps a VPN service in the foreground, so Android doesn't treat it as ordinary background work. */
internal object ServiceNotification {
    private const val CHANNEL = "quietroute_status"

    fun show(service: Service, id: Int, title: String, text: String) {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            service.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, "VPN status", NotificationManager.IMPORTANCE_LOW),
            )
            Notification.Builder(service, CHANNEL)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(service)
        }
        val open = PendingIntent.getActivity(
            service, id,
            Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = builder.setSmallIcon(R.drawable.ic_power).setContentTitle(title).setContentText(text)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        // Android can refuse this after restarting us in the background; the tunnel still works then.
        runCatching { ServiceCompat.startForeground(service, id, notification, type) }
    }

    fun hide(service: Service) = ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE)
}
