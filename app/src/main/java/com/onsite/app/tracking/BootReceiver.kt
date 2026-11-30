package com.onsite.app.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import com.onsite.app.core.Role
import com.onsite.app.data.local.AlertType
import com.onsite.app.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Restarts tracking after reboot / app update using only cached pairing data
 * (EncryptedSharedPreferences + Room) — no network, no re-pairing, no UI.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = AppGraph.prefs
        if (prefs.role == Role.OWNER) {
            // Owner phone: bring the live alert listener back after reboot / app update.
            com.onsite.app.notifications.OwnerAlertService.sync(context)
            return
        }
        if (prefs.role != Role.WORKER || !prefs.isPaired || !prefs.setupComplete || prefs.unpairedRemotely) return
        L.i("BootReceiver: ${intent.action}")
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    AlertManager.raise(context, AlertType.APP_UPDATED, "Now on version ${com.onsite.app.BuildConfig.VERSION_NAME}")
                } else {
                    val off = prefs.lastShutdownAt
                    val detail = if (off > 0) "Was off since " +
                        SimpleDateFormat("HH:mm, d MMM", Locale.getDefault()).format(Date(off)) else "Unexpected restart"
                    prefs.lastShutdownAt = 0L
                    AlertManager.raise(context, AlertType.DEVICE_REBOOTED, detail)
                }
                SyncScheduler.schedulePeriodic(context)
                TrackingService.start(context, TrackingService.ACTION_SAMPLE_NOW)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Best-effort: power-off broadcasts are not guaranteed (battery pull, crash). */
class ShutdownReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = AppGraph.prefs
        if (prefs.role != Role.WORKER || !prefs.isPaired) return
        val now = System.currentTimeMillis()
        prefs.lastShutdownAt = now
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                AlertManager.raise(context, AlertType.DEVICE_SHUTDOWN, null, at = now)
            } finally {
                pending.finish()
            }
        }
    }
}
