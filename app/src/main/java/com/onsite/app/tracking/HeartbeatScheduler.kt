package com.onsite.app.tracking

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.onsite.app.core.AppGraph
import com.onsite.app.core.Role

/**
 * Doze-tolerant wake-up. setAndAllowWhileIdle() fires even in Doze (at most
 * ~once per 9 min per app), which fits a 10-min cadence without needing the
 * restricted SCHEDULE_EXACT_ALARM permission.
 */
object HeartbeatScheduler {
    private const val REQ = 4201

    fun schedule(context: Context, delayMs: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        am.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + delayMs,
            pending(context),
        )
    }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(pending(context))
    }

    private fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQ, Intent(context, HeartbeatReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class HeartbeatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = AppGraph.prefs
        if (prefs.role != Role.WORKER || !prefs.isPaired || prefs.unpairedRemotely) return
        // If the service is alive this just delivers a TICK; if it was killed, this restarts it.
        if (!TrackingService.start(context, TrackingService.ACTION_TICK)) {
            HeartbeatScheduler.schedule(context, 5 * 60_000L) // try again shortly
        }
    }
}
