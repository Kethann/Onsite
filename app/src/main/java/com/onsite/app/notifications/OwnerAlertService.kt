package com.onsite.app.notifications

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import com.onsite.app.core.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Owner phone: keeps a Firestore listener on the alerts collection while the app
 * is closed, so alerts pop up within seconds. Needed because the Spark plan has
 * no Cloud Functions to send FCM pushes. Uses the remoteMessaging FGS type
 * (no daily time limit, allowed to start at boot).
 */
class OwnerAlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        ServiceCompat.startForeground(this, Notifications.OWNER_WATCH_ID, Notifications.ownerWatchNotification(this), type)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!shouldRun()) { stopSelf(); return START_NOT_STICKY }
        AppGraph.ownerRepository.watchAlerts(scope)
        return START_STICKY
    }

    override fun onDestroy() {
        AppGraph.ownerRepository.stopWatchingAlerts()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun shouldRun(): Boolean {
            val prefs = AppGraph.prefs
            return prefs.role == Role.OWNER && !prefs.demoMode && prefs.ownerLiveAlerts &&
                AppGraph.ownerRepository.ownerId != null
        }

        /** Start or stop to match the current settings. Safe to call often. */
        fun sync(context: Context) {
            val intent = Intent(context, OwnerAlertService::class.java)
            if (shouldRun()) {
                runCatching { ContextCompat.startForegroundService(context, intent) }
                    .onFailure { L.w("OwnerAlertService start failed", it) }
            } else {
                context.stopService(intent)
            }
        }
    }
}
