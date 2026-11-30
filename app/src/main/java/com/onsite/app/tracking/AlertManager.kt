package com.onsite.app.tracking

import android.content.Context
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertType
import com.onsite.app.sms.SmsAlertSender
import com.onsite.app.sync.SyncScheduler
import java.util.UUID

/**
 * Worker-device alert pipeline: always queue in the Room outbox first (so the
 * alert survives anything), then — for the short critical list only — try the
 * SMS fallback if there's no data, then ask WorkManager to flush ASAP.
 */
object AlertManager {

    suspend fun raise(
        context: Context,
        type: AlertType,
        detail: String? = null,
        lat: Double? = null,
        lng: Double? = null,
        at: Long = System.currentTimeMillis(),
    ): AlertEventEntity? {
        val prefs = AppGraph.prefs
        val ownerId = prefs.ownerId ?: return null
        val workerName = prefs.workerName ?: "Worker"
        val alert = AlertEventEntity(
            id = UUID.randomUUID().toString(),
            ownerId = ownerId,
            workerId = prefs.workerId,
            workerName = workerName,
            siteId = prefs.siteId,
            type = type,
            severity = type.severity,
            message = listOfNotNull("$workerName: ${type.label}", detail).joinToString(" — "),
            createdAt = at,
            lat = lat,
            lng = lng,
        )
        AppGraph.db.outboxDao().enqueueAlert(alert)
        L.i("Alert queued: ${alert.type} ${alert.message}")

        if (type.smsEligible) {
            runCatching {
                if (SmsAlertSender.sendIfNoData(context, alert)) AppGraph.db.outboxDao().markSmsSent(alert.id)
            }.onFailure { L.w("SMS fallback failed", it) }
        }
        // Send straight away from here: waiting for the background job can take minutes on an idle phone.
        if (com.onsite.app.core.DeviceStatus.hasInternet(context)) {
            runCatching { com.onsite.app.sync.OutboxFlusher.flush() }.onFailure { L.w("instant alert send failed; background job will retry", it) }
        }
        SyncScheduler.requestImmediate(context) // safety net / retry
        return alert
    }
}
