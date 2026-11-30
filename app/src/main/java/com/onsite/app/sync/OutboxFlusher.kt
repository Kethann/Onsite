package com.onsite.app.sync

import com.google.firebase.firestore.SetOptions
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import com.onsite.app.data.local.LocationEventEntity
import com.onsite.app.data.local.ZoneStatus
import com.onsite.app.data.remote.FirebaseProvider
import com.onsite.app.data.remote.Mappers
import com.onsite.app.data.remote.Paths
import com.onsite.app.tracking.TrackingService
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

/**
 * Sends waiting alerts and location fixes to the owner right now.
 *
 * Used by the background sync job (every ~15 min) and, importantly, straight from the tracking service
 * the moment an alert is raised or a live fix is taken. Waiting for WorkManager can take minutes on an idle
 * phone (Doze), which is far too slow for "the worker just crossed the border".
 * Every row is written under its own id, so a repeated flush overwrites, it never duplicates.
 */
object OutboxFlusher {
    private val lock = Mutex()
    private const val BATCH = 200 // Firestore batch limit is 500 writes
    private const val COMMIT_TIMEOUT_MS = 30_000L

    /** Alerts first (time-critical), then locations, oldest first. Throws on network/server errors. */
    suspend fun flush() = lock.withLock {
        val prefs = AppGraph.prefs
        if (prefs.demoMode || !FirebaseProvider.available) return@withLock
        val outbox = AppGraph.db.outboxDao()
        val fs = FirebaseProvider.requireDb()
        val ownerId = prefs.ownerId ?: return@withLock
        val workerId = prefs.workerId ?: return@withLock
        if (FirebaseProvider.auth()?.currentUser == null) {
            L.w("No Firebase session on device; cannot sync (re-pair needed)")
            return@withLock
        }

        while (true) {
            val batch = outbox.pendingAlerts(BATCH)
            if (batch.isEmpty()) break
            outbox.bumpAlertAttempts(batch.map { it.id })
            withTimeout(COMMIT_TIMEOUT_MS) {
                fs.batch().apply {
                    batch.forEach { set(Paths.alerts(fs, ownerId).document(it.id), Mappers.alertToMap(it), SetOptions.merge()) }
                }.commit().await()
            }
            outbox.markAlertsSynced(batch.map { it.id })
        }

        while (true) {
            val batch = outbox.pendingLocations(BATCH)
            if (batch.isEmpty()) break
            outbox.bumpLocationAttempts(batch.map { it.id })
            val newest = batch.maxBy { it.recordedAt }
            withTimeout(COMMIT_TIMEOUT_MS) {
                fs.batch().apply {
                    // Movement history is only kept near the border or outside it. Fixes well inside the green
                    // zone still refresh the worker's live status below, but are not stored as trail points.
                    batch.filter { isTrailPoint(it) }.forEach {
                        set(Paths.locations(fs, ownerId, workerId).document(it.id), Mappers.locationToMap(it))
                    }
                    update(Paths.workers(fs, ownerId).document(workerId), liveStatus(newest))
                }.commit().await()
            }
            outbox.markLocationsSynced(batch.map { it.id }, System.currentTimeMillis())
        }
    }

    private fun isTrailPoint(e: LocationEventEntity): Boolean =
        e.zoneStatus != ZoneStatus.INSIDE || (e.distanceToBoundaryM ?: 0.0) <= TrackingService.NEAR_BORDER_M

    private fun liveStatus(e: LocationEventEntity): Map<String, Any?> = mapOf(
        "lastLat" to e.lat,
        "lastLng" to e.lng,
        "lastAccuracy" to e.accuracyM.toDouble(),
        "lastBattery" to e.battery,
        "charging" to e.charging,
        "lastStatus" to e.zoneStatus.name,
        "lastDistanceM" to e.distanceToBoundaryM,
        "lastUpdate" to e.recordedAt,
    )
}
