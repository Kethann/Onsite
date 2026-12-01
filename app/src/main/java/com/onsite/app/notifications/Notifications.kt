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
import android.provider.Settings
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
    /** Android insists on one notification while tracking runs; this channel keeps it as invisible as the system allows. */
    const val CH_TRACKING = "tracking_hidden"
    private const val CH_TRACKING_OLD = "tracking"
    /** Pre-v2 single owner channel; deleted on start (channel importance can't be changed in place). */
    private const val CH_OWNER_ALERTS_OLD = "owner_alerts"
    const val CH_OWNER_CRITICAL = "owner_critical"
    const val CH_OWNER_WARNING = "owner_warning"
    const val CH_OWNER_INFO = "owner_info"
    const val CH_OWNER_WATCH = "owner_watch"
    const val OWNER_WATCH_ID = 1002
    const val CH_UPDATES = "updates"
    const val TRACKING_ID = 1001
    const val CH_LOCATION_REMINDER = "location_reminder"
    private const val LOCATION_REMINDER_ID = 1003
    const val EXTRA_OPEN_ALERTS = "open_alerts"
    const val EXTRA_ALERT_ID = "alert_id"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        // Worker: quiet, non-alarming, no sound/vibration/heads-up.
        val tracking = NotificationChannel(CH_TRACKING, "Background service", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Shows that OnSite is running during your shift"
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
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
        val locationReminder = NotificationChannel(CH_LOCATION_REMINDER, "Location reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Reminds you to turn location back on so OnSite can check you in"
        }
        nm.deleteNotificationChannel(CH_OWNER_ALERTS_OLD)
        nm.deleteNotificationChannel(CH_TRACKING_OLD)
        nm.createNotificationChannels(listOf(tracking, updates))
        if (AppGraph.prefs.role == Role.WORKER) nm.createNotificationChannel(locationReminder)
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
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    fun showLocationReminder(context: Context) {
        if (!canPost(context)) return
        createChannels(context)
        val enable = PendingIntent.getActivity(
            context, LOCATION_REMINDER_ID, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CH_LOCATION_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_onsite)
            .setContentTitle("Location is switched off")
            .setContentText("Tap to turn on location and resume OnSite check-ins.")
            .setContentIntent(enable)
            .addAction(R.drawable.ic_stat_onsite, "Turn on location", enable)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(LOCATION_REMINDER_ID, notification)
        } catch (_: SecurityException) { }
    }

    fun cancelLocationReminder(context: Context) {
        NotificationManagerCompat.from(context).cancel(LOCATION_REMINDER_ID)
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

    fun cancelOwnerAlert(context: Context, alertId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(alertId.hashCode()) }
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun showOwnerAlert(context: Context, alert: AlertEventEntity) {
        if (AppGraph.prefs.role != Role.OWNER || !canPost(context)) return
        val open = PendingIntent.getActivity(
            context, alert.id.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_ALERTS, true).putExtra(EXTRA_ALERT_ID, alert.id)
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
