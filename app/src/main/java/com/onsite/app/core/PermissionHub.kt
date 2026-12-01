package com.onsite.app.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.onsite.app.admin.OnSiteDeviceAdminReceiver
import com.onsite.app.update.UpdateChecker

/**
 * Everything the app needs from the phone, in one list, with a live "is it
 * granted right now?" check for each. The UI ([com.onsite.app.ui.common.rememberPermissionState])
 * walks this list so the user never has to hunt through system Settings.
 *
 * [required] items block worker setup; the rest are recommended / optional.
 */
enum class AppPermission(val title: String, val why: String, val required: Boolean) {
    LOCATION("Location", "Confirms you're at your work site.", true),
    BACKGROUND_LOCATION("Location: all the time", "Keeps tracking working with the phone in your pocket.", true),
    GPS("Location switched on", "The phone's location switch must stay on.", true),
    NOTIFICATIONS("Notifications", "Shows alerts and reminders when location is switched off.", false),
    BATTERY("Run in background", "Stops the phone from pausing OnSite to save battery.", false),
    UPDATES("Automatic updates", "Lets OnSite update itself quietly.", true),
    ADMIN("Device protection", "Stops OnSite being uninstalled by accident.", true),
    CAMERA("Camera", "Lets you scan the QR code that links this phone.", false),
    SMS("Emergency text alerts", "Optional. Texts your supervisor your location if there is no mobile data.", false),
    RECEIVE_SMS("Location texts", "Optional. Shows a worker on the map when their phone has no mobile data and texts its location.", false),
}

object PermissionHub {

    /** Everything a worker phone needs. */
    val worker: List<AppPermission> = listOf(
        AppPermission.LOCATION, AppPermission.BACKGROUND_LOCATION, AppPermission.GPS,
        AppPermission.NOTIFICATIONS,
        AppPermission.BATTERY, AppPermission.UPDATES,
        AppPermission.ADMIN, AppPermission.CAMERA, AppPermission.SMS,
    )

    /** What matters once a worker phone is set up (the camera was only for scanning the link QR). */
    val workerRunning: List<AppPermission> = worker.filter { it != AppPermission.CAMERA }

    /** The owner phone only needs alerts to arrive and updates to install. */
    val owner: List<AppPermission> = listOf(
        AppPermission.NOTIFICATIONS, AppPermission.RECEIVE_SMS, AppPermission.BATTERY, AppPermission.UPDATES,
    )

    /** False when the item makes no sense on this device (e.g. SMS on a Wi-Fi tablet). */
    fun isApplicable(context: Context, p: AppPermission): Boolean = when (p) {
        AppPermission.BACKGROUND_LOCATION -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        AppPermission.SMS, AppPermission.RECEIVE_SMS -> context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        AppPermission.CAMERA -> context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        else -> true
    }

    fun isGranted(context: Context, p: AppPermission): Boolean = when (p) {
        AppPermission.LOCATION ->
            has(context, Manifest.permission.ACCESS_FINE_LOCATION) || has(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        AppPermission.BACKGROUND_LOCATION ->
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || has(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        AppPermission.GPS -> context.getSystemService(android.location.LocationManager::class.java)
            ?.let { LocationManagerCompat.isLocationEnabled(it) } == true
        AppPermission.NOTIFICATIONS -> NotificationManagerCompat.from(context).areNotificationsEnabled() && !alertChannelBlocked(context)
        AppPermission.BATTERY -> DeviceStatus.isIgnoringBatteryOptimizations(context)
        AppPermission.UPDATES -> UpdateChecker.canInstall(context)
        AppPermission.ADMIN -> OnSiteDeviceAdminReceiver.isActive(context)
        AppPermission.SMS -> has(context, Manifest.permission.SEND_SMS)
        AppPermission.RECEIVE_SMS -> has(context, Manifest.permission.RECEIVE_SMS)
        AppPermission.CAMERA -> has(context, Manifest.permission.CAMERA)
    }

    /** The owner can also switch off just the alert channel in system settings; then nothing would pop up. */
    private fun alertChannelBlocked(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || AppGraph.prefs.role != Role.OWNER) return false
        val nm = context.getSystemService(android.app.NotificationManager::class.java) ?: return false
        return listOf(
            com.onsite.app.notifications.Notifications.CH_OWNER_CRITICAL,
            com.onsite.app.notifications.Notifications.CH_OWNER_WARNING,
        ).any { nm.getNotificationChannel(it)?.importance == android.app.NotificationManager.IMPORTANCE_NONE }
    }

    private fun has(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
