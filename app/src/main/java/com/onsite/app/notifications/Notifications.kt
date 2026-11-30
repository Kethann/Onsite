package com.onsite.app.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.onsite.app.MainActivity
import com.onsite.app.R
import com.onsite.app.core.AppGraph
import com.onsite.app.core.Role
import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertSeverity

object Notifications {
    const val CH_TRACKING = "tracking"
    /** Pre-v2 single owner channel; deleted on start (channel importance can't be changed in place). */
    private const val CH_OWNER_ALERTS_OLD = "owner_alerts"
    const val CH_OWNER_CRITICAL = "owner_critical"
    const val CH_OWNER_WARNING = "owner_warning"
    const val CH_OWNER_INFO = "owner_info"
    const val CH_OWNER_WATCH = "owner_watch"
    const val OWNER_WATCH_ID = 1002
    const val CH_UPDATES = "updates"
    const val CH_WORKER_NOTICE = "worker_notice"
    const val CH_WORKER_NOTICE_INFO = "worker_notice_info"
    const val TRACKING_ID = 1001
    const val EXTRA_OPEN_ALERTS = "open_alerts"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        // Worker: quiet, non-alarming, no sound/vibration/heads-up.
        val tracking = NotificationChannel(CH_TRACKING, "Tracking status", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shows that OnSite is running during your shift"
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        // Owner: one channel per severity so the supervisor can tune each in system settings.
        val critical = NotificationChannel(CH_OWNER_CRITICAL, "Critical worker alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Left the site / beyond L3, phone switched off, location turned off"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 250, 600, 250, 600)
            enableLights(true)
            lightColor = android.graphics.Color.RED
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val warning = NotificationChannel(CH_OWNER_WARNING, "Worker warnings", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Left the green zone, entered the amber or red zone, battery low, device offline or restarted"
            enableVibration(true)
        }
        val info = NotificationChannel(CH_OWNER_INFO, "Worker updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Returned to site, location turned back on"
        }
        val watch = NotificationChannel(CH_OWNER_WATCH, "Live alert connection", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Keeps OnSite listening for worker alerts while the app is closed"
            setShowBadge(false)
        }
        val updates = NotificationChannel(CH_UPDATES, "App updates", NotificationManager.IMPORTANCE_DEFAULT)
        nm.deleteNotificationChannel(CH_OWNER_ALERTS_OLD)
        nm.createNotificationChannels(listOf(tracking, updates))
        // Worker phone: notices that tell the worker what is happening (leaving the site, location off, low battery…).
        if (AppGraph.prefs.role != Role.OWNER) {
            nm.createNotificationChannels(listOf(
                NotificationChannel(CH_WORKER_NOTICE, "Important notices", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Leaving the site area, location turned off, low battery, no internet"
                    enableVibration(true)
                },
                NotificationChannel(CH_WORKER_NOTICE_INFO, "Status notices", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Back on site, location back on, phone restarted"
                },
            ))
        }
        // Supervisor alert channels only exist on the owner's phone.
        val ownerChannels = listOf(critical, warning, info, watch)
        if (AppGraph.prefs.role == Role.OWNER) nm.createNotificationChannels(ownerChannels)
        else ownerChannels.forEach { nm.deleteNotificationChannel(it.id) }
    }

    fun trackingNotification(context: Context, text: String): Notification {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CH_TRACKING)
            .setSmallIcon(R.drawable.ic_stat_onsite)
            .setContentTitle(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    fun ownerWatchNotification(context: Context): Notification {
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CH_OWNER_WATCH)
            .setSmallIcon(R.drawable.ic_stat_onsite)
            .setContentTitle("Watching for worker alerts")
            .setContentText("You'll get a pop-up as soon as a worker needs attention.")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    /**
     * Tells the worker, in plain words, about the same events the supervisor is told about.
     * Same text goes out as the alert, so there are no surprises. Skipped types: phone switched off
     * (can't show) and supervisor-only ones.
     */
    fun showWorkerNotice(context: Context, type: com.onsite.app.data.local.AlertType, detail: String?) {
        if (AppGraph.prefs.role != Role.WORKER || !canPost(context)) return
        val (title, text) = when (type) {
            com.onsite.app.data.local.AlertType.ZONE_EXIT -> "You have left the work site" to "Please return to the site. Your supervisor has been told."
            com.onsite.app.data.local.AlertType.ZONE_ENTER -> "Back on site" to "Thanks. Your supervisor can see you are back."
            com.onsite.app.data.local.AlertType.LAYER_2 -> "You left the green zone" to "You are in the amber zone. Please head back to the site."
            com.onsite.app.data.local.AlertType.LAYER_3 -> "You are entering the red zone" to "Return to the site now. Your supervisor has been told."
            com.onsite.app.data.local.AlertType.BEYOND_LAYERS -> "You crossed the red line" to "Your supervisor can now see your live location. Please return immediately."
            com.onsite.app.data.local.AlertType.GPS_DISABLED -> "Location is turned off" to "Turn it back on so OnSite can work. Your supervisor has been told."
            com.onsite.app.data.local.AlertType.GPS_ENABLED -> "Location is back on" to "Thank you."
            com.onsite.app.data.local.AlertType.PERMISSION_REVOKED -> "Location permission was removed" to "Open OnSite and tap \"Fix everything\"."
            com.onsite.app.data.local.AlertType.ADMIN_DISABLED -> "Device protection was turned off" to "Open OnSite and tap \"Fix everything\"."
            com.onsite.app.data.local.AlertType.DEVICE_REBOOTED -> "Phone restarted" to "OnSite is running again."
            com.onsite.app.data.local.AlertType.BATTERY_LOW, com.onsite.app.data.local.AlertType.BATTERY_CRITICAL ->
                "Battery is low${detail?.let { " ($it)" } ?: ""}" to "Please charge your phone."
            com.onsite.app.data.local.AlertType.DEVICE_OFFLINE -> "No internet connection" to "Connect to Wi-Fi or mobile data."
            else -> return
        }
        val important = type.severity != AlertSeverity.INFO
        val open = PendingIntent.getActivity(
            context, 3, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, if (important) CH_WORKER_NOTICE else CH_WORKER_NOTICE_INFO)
            .setSmallIcon(R.drawable.ic_stat_onsite)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(if (important) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(2000 + type.ordinal, n) }
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun showOwnerAlert(context: Context, alert: AlertEventEntity) {
        if (AppGraph.prefs.role != Role.OWNER || !canPost(context)) return
        val open = PendingIntent.getActivity(
            context, alert.id.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_ALERTS, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val channel = when (alert.severity) {
            AlertSeverity.CRITICAL -> CH_OWNER_CRITICAL
            AlertSeverity.WARNING -> CH_OWNER_WARNING
            AlertSeverity.INFO -> CH_OWNER_INFO
        }
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_onsite)
            .setContentTitle(alert.type.label)
            .setContentText(alert.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setWhen(alert.createdAt)
            .setPriority(if (alert.severity == AlertSeverity.INFO) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (alert.severity == AlertSeverity.CRITICAL) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(if (alert.severity == AlertSeverity.CRITICAL) 0xFFC62828.toInt() else 0xFF1B6B4E.toInt())
            .setGroup("owner_alerts")
            .build()
        try {
            NotificationManagerCompat.from(context).notify(alert.id.hashCode(), n)
        } catch (_: SecurityException) { }
    }
}
