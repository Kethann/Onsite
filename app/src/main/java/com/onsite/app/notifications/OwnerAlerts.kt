package com.onsite.app.notifications

import android.content.Context
import com.onsite.app.data.local.AlertEventEntity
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

    suspend fun deliver(context: Context, alerts: List<AlertEventEntity>) = mutex.withLock {
        for (a in alerts) {
            if (!delivered.add(a.id)) continue
            if (delivered.size > 500) delivered.remove(delivered.first())
            // Always a normal phone notification (stays in the shade); plus a dialog when the app is on screen.
            Notifications.showOwnerAlert(context, a)
            if (uiVisible && _popups.subscriptionCount.value > 0) _popups.tryEmit(a)
        }
    }
}
