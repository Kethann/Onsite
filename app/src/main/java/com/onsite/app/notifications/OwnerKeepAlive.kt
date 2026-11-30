package com.onsite.app.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Safety net for the owner's alerts: phones sometimes stop the always-on listener (app swiped away, battery saver).
 * Every 10 minutes this alarm restarts it and fetches anything it missed, so alerts still arrive with the app closed.
 */
object OwnerKeepAlive {
    private const val REQ = 4301
    private const val EVERY_MS = 10 * 60_000L

    fun schedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val at = SystemClock.elapsedRealtime() + EVERY_MS
        val exactOk = android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        val done = exactOk && runCatching {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(context))
        }.isSuccess
        if (!done) am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(context))
    }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(pending(context))
    }

    private fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQ, Intent(context, OwnerKeepAliveReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class OwnerKeepAliveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!OwnerAlertService.shouldRun()) return
        OwnerKeepAlive.schedule(context)
        OwnerAlertService.sync(context) // restarts the listener if the phone stopped it
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { AppGraph.ownerRepository.pollNewAlerts() } catch (e: Exception) { L.w("keep-alive poll failed", e) }
            finally { pending.finish() }
        }
    }
}
