package com.onsite.app.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.onsite.app.BuildConfig
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import com.onsite.app.core.Role
import com.onsite.app.data.local.LocationEventEntity
import com.onsite.app.data.remote.FirebaseProvider
import com.onsite.app.data.remote.Mappers
import com.onsite.app.data.remote.Paths
import com.onsite.app.tracking.TrackingService
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

/**
 * Flushes the Room outbox to Firestore.
 *
 * Idempotency: every outbox row's UUID is its Firestore document id, and rows
 * are marked synced only after their batch commits. If the process dies after
 * commit but before markSynced, the next run re-writes the same documents —
 * an overwrite, never a duplicate.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val prefs = AppGraph.prefs
        if (prefs.demoMode || !FirebaseProvider.available) return Result.success()
        return try {
            when (prefs.role) {
                Role.WORKER -> {
                    syncWorkerDevice()
                    // The phone may have stopped tracking; this revives it (it is a no-op if already running).
                    val p = AppGraph.prefs
                    if (p.isPaired && p.setupComplete && !p.unpairedRemotely && !TrackingService.running.value) {
                        TrackingService.start(applicationContext)
                    }
                }
                Role.OWNER -> {
                    AppGraph.ownerRepository.pollNewAlerts()
                    com.onsite.app.notifications.OwnerAlertService.sync(applicationContext)
                }
                null -> Unit
            }
            // Self-update in the background (silent on Android 12+ once the one-time grant is given).
            if (prefs.role != null) com.onsite.app.ui.UpdateController.autoUpdate(applicationContext)
            Result.success()
        } catch (e: FirebaseFirestoreException) {
            L.w("sync failed: ${e.code}", e)
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                // Device was unpaired server-side; refresh will flag it. Don't hot-loop.
                runCatching { AppGraph.workerRepository.refreshFromServer() }
                Result.success()
            } else Result.retry()
        } catch (e: Exception) {
            L.w("sync failed", e)
            Result.retry()
        }
    }

    private suspend fun syncWorkerDevice() {
        val prefs = AppGraph.prefs
        val outbox = AppGraph.db.outboxDao()
        val fs = FirebaseProvider.requireDb()
        val ownerId = prefs.ownerId ?: return
        val workerId = prefs.workerId ?: return
        if (FirebaseProvider.auth()?.currentUser == null) {
            L.w("No Firebase session on device; cannot sync (re-pair needed)")
            return
        }

        // 1) Alerts first — they're the time-critical ones.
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

        // 2) Location fixes, oldest first; the newest one also updates the worker's live status.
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

        // 3) Heartbeat even with no new fix (e.g. off shift) so the owner sees the device is alive.
        withTimeout(COMMIT_TIMEOUT_MS) {
            Paths.workers(fs, ownerId).document(workerId).update(heartbeat()).await()
        }

        // 4) Pull site/config changes; detect remote unpair.
        if (!AppGraph.workerRepository.refreshFromServer()) {
            TrackingService.stop(applicationContext)
        }

        prefs.lastSyncAt = System.currentTimeMillis()
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        outbox.pruneSyncedLocations(cutoff)
        outbox.pruneSyncedAlerts(cutoff)
    }

    private fun isTrailPoint(e: LocationEventEntity): Boolean =
        e.zoneStatus != com.onsite.app.data.local.ZoneStatus.INSIDE ||
            (e.distanceToBoundaryM ?: 0.0) <= TrackingService.NEAR_BORDER_M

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

    private fun heartbeat(): Map<String, Any?> {
        val ctx = applicationContext
        val b = com.onsite.app.core.DeviceStatus.battery(ctx)
        val gps = com.onsite.app.tracking.LocationProvider(ctx).isLocationEnabled()
        return mapOf(
            "lastBattery" to b.percent,
            "charging" to b.charging,
            "gpsEnabled" to gps,
            "intervalMin" to TrackingService.intervalMinutes(b.percent, b.charging),
            "appVersion" to BuildConfig.VERSION_CODE,
            "lastUpdate" to System.currentTimeMillis(),
        )
    }

    companion object {
        private const val BATCH = 200 // Firestore batch limit is 500 writes
        private const val COMMIT_TIMEOUT_MS = 30_000L
        private const val RETENTION_MS = 7L * 24 * 60 * 60_000L
    }
}
