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

        // 1) + 2) Alerts first, then location fixes (shared with the instant send from the tracking service).
        OutboxFlusher.flush()

        // 3) Heartbeat even with no new fix (e.g. off shift) so the owner sees the device is alive.
        // (Skipped outside tracking hours or while the owner has switched this worker off: nothing regular is
        // sent then, to save the free quota.)
        if (prefs.trackingActive(System.currentTimeMillis())) withTimeout(COMMIT_TIMEOUT_MS) {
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
