package com.onsite.app.notifications

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.onsite.app.core.AppGraph
import com.onsite.app.core.Role
import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * FCM receiver for the owner app. On the Spark plan there is no server code to
 * fan alerts out, so the primary alert path is Firestore listeners + a 15-min
 * poll; this service handles pushes sent from the Firebase console or from a
 * backend you add later (data keys: type, message, workerName).
 */
class OnSiteMessagingService : FirebaseMessagingService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        if (AppGraph.prefs.role == Role.OWNER) scope.launch { AppGraph.ownerRepository.registerFcmToken(token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        // Worker phones never show supervisor alerts, even if a push reaches them.
        if (AppGraph.prefs.role != Role.OWNER) return
        val data = message.data
        val type = AlertType.from(data["type"]) ?: AlertType.DEVICE_OFFLINE
        val text = data["message"] ?: message.notification?.body ?: return
        Notifications.showOwnerAlert(
            this,
            AlertEventEntity(
                id = data["alertId"] ?: UUID.randomUUID().toString(),
                ownerId = AppGraph.prefs.ownerId.orEmpty(),
                workerId = data["workerId"], workerName = data["workerName"], siteId = null,
                type = type, severity = type.severity, message = text, createdAt = System.currentTimeMillis(),
            ),
        )
    }
}
