package com.onsite.app.notifications

import android.content.Context
import com.onsite.app.core.AppGraph
import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertType
import com.onsite.app.data.local.ZoneStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single delivery point for owner alerts. Each alert is shown once (de-duplicated
 * by id across the in-app listener, the background service and the poll worker):
 *  - always         → system heads-up notification (critical / warning / info channel)
 *  - app on screen  → additionally an in-app pop-up dialog (OwnerHome collects [popups])
 */
object OwnerAlerts {
    private val _popups = MutableSharedFlow<AlertEventEntity>(extraBufferCapacity = 32)
    val popups: SharedFlow<AlertEventEntity> = _popups

    /** Set by MainActivity onStart/onStop. */
    @Volatile var uiVisible: Boolean = false

    private val mutex = Mutex()
    private val delivered = LinkedHashSet<String>()

    /** Routine events: silent while the worker is in the green zone. Zone crossings and anything that
     *  means tracking was lost or tampered with (location off, offline, switched off, …) always notify. */
    private val routine = setOf(
        AlertType.ZONE_ENTER, AlertType.SETUP_DONE, AlertType.APP_UPDATED, AlertType.GPS_ENABLED,
        AlertType.DEVICE_REBOOTED, AlertType.BATTERY_LOW, AlertType.BATTERY_RESTRICTED, AlertType.UPDATES_BLOCKED,
    )

    private suspend fun isQuietInGreen(a: AlertEventEntity): Boolean {
        if (a.type !in routine) return false
        if (a.type == AlertType.ZONE_ENTER) return true // back in the green zone by definition
        val zone = a.workerId?.let { runCatching { AppGraph.db.workerDao().get(it)?.lastZoneStatus }.getOrNull() }
        return zone == ZoneStatus.INSIDE || zone == ZoneStatus.NEAR_BOUNDARY
    }

    suspend fun deliver(context: Context, alerts: List<AlertEventEntity>) = mutex.withLock {
        for (a in alerts) {
            if (!delivered.add(a.id)) continue
            if (delivered.size > 500) delivered.remove(delivered.first())
            // Routine news about a worker who is inside the green zone stays in the Alerts list only:
            // no phone notification, no pop-up. Everything else gets both (notification + dialog if the app is open).
            if (isQuietInGreen(a)) continue
            Notifications.showOwnerAlert(context, a)
            if (uiVisible && _popups.subscriptionCount.value > 0) _popups.tryEmit(a)
        }
    }
}
