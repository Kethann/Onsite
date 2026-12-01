package com.onsite.app.data.remote

import android.content.Context
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.onsite.app.BuildConfig
import com.onsite.app.core.L
import com.onsite.app.core.SecurePrefs
import com.onsite.app.data.local.OnSiteDatabase
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.geo.GeoPoint
import kotlinx.coroutines.tasks.await

/**
 * Worker-device side: pairing and pulling assignment/config from the server.
 *
 * Devices sign in with Firebase Anonymous Auth (free on Spark). The resulting
 * uid is bound to exactly one worker record by the pairing claim, and the
 * security rules only let that uid write that worker's telemetry.
 */
class WorkerRepository(
    private val context: Context,
    private val db: OnSiteDatabase,
    private val prefs: SecurePrefs,
) {
    sealed class PairingError(message: String) : Exception(message) {
        class InvalidFormat : PairingError("That code doesn't look right. It should look like EMP101-7KQ2MX.")
        class NotFound : PairingError("Code not recognised. Check it with your supervisor.")
        class AlreadyUsed : PairingError("This code is already linked to another phone. Ask your supervisor for a new code.")
        class Offline : PairingError("No internet connection. Connect to Wi-Fi or mobile data and try again.")
        class NotConfigured : PairingError("This app build isn't connected to a server yet.")
    }

    data class Pairing(val workerName: String, val siteName: String?)

    suspend fun pair(rawCode: String): Pairing {
        val code = PairingCodes.normalize(rawCode)
        if (!PairingCodes.isValid(code)) throw PairingError.InvalidFormat()
        if (!FirebaseProvider.available) throw PairingError.NotConfigured()
        val auth = FirebaseProvider.requireAuth()
        val fs = FirebaseProvider.requireDb()
        try {
            val user = auth.currentUser ?: auth.signInAnonymously().await().user ?: throw PairingError.Offline()
            val pc = Paths.pairingCode(fs, code).get(Source.SERVER).await()
            if (!pc.exists()) throw PairingError.NotFound()
            val ownerId = pc.getString("ownerId") ?: throw PairingError.NotFound()
            val workerId = pc.getString("workerId") ?: throw PairingError.NotFound()

            // Claim + device registration in one atomic batch; rules verify the code via getAfter().
            val now = System.currentTimeMillis()
            fs.batch().apply {
                update(Paths.workers(fs, ownerId).document(workerId), mapOf(
                    "deviceUid" to user.uid, "pairedAt" to now, "claimCode" to code,
                ))
                set(Paths.devices(fs, ownerId).document(user.uid), mapOf("workerId" to workerId, "pairedAt" to now))
            }.commit().await()

            prefs.ownerId = ownerId
            prefs.workerId = workerId
            prefs.deviceUid = user.uid
            prefs.unpairedRemotely = false
            refreshFromServer()
            val site = prefs.siteId?.let { db.siteDao().get(it) }
            return Pairing(
                workerName = prefs.workerName ?: "",
                siteName = site?.name,
            )
        } catch (e: FirebaseFirestoreException) {
            L.w("pairing failed: ${e.code}", e)
            throw when (e.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED -> PairingError.AlreadyUsed()
                FirebaseFirestoreException.Code.UNAVAILABLE -> PairingError.Offline()
                FirebaseFirestoreException.Code.NOT_FOUND -> PairingError.NotFound()
                else -> e
            }
        } catch (e: com.google.firebase.FirebaseNetworkException) {
            throw PairingError.Offline()
        }
    }

    /**
     * Pulls the worker's name/site assignment, the site geometry and the
     * owner's device config into the local cache. Returns false if the
     * supervisor has removed or re-issued this worker (device is unpaired).
     */
    suspend fun refreshFromServer(): Boolean {
        val fs = FirebaseProvider.db() ?: return true
        val ownerId = prefs.ownerId ?: return false
        val workerId = prefs.workerId ?: return false
        val uid = FirebaseProvider.auth()?.currentUser?.uid ?: return true

        val workerDoc = try {
            Paths.workers(fs, ownerId).document(workerId).get(Source.SERVER).await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) { markUnpaired(); return false }
            throw e
        }
        if (!workerDoc.exists() || workerDoc.getString("deviceUid") != uid) { markUnpaired(); return false }
        val worker = Mappers.workerFromDoc(ownerId, workerDoc) ?: return true
        prefs.workerName = worker.name
        prefs.siteId = worker.siteId
        prefs.updatePushAt = workerDoc.getLong("updatePushAt") ?: 0L
        prefs.workerTracking = com.onsite.app.schedule.WorkerTracking.from(worker.tracking)
        db.workerDao().upsert(worker)

        worker.siteId?.let { sid ->
            val siteDoc = Paths.sites(fs, ownerId).document(sid).get(Source.SERVER).await()
            Mappers.siteFromDoc(ownerId, siteDoc)?.let { db.siteDao().upsert(it) }
        }
        // The site may have changed: re-arm the border rings around it.
        runCatching { com.onsite.app.tracking.GeofenceManager.sync(com.onsite.app.core.AppGraph.appContext) }
        runCatching {
            val cfg = Paths.deviceConfig(fs, ownerId).get(Source.SERVER).await()
            cfg.getString("smsNumber")?.let { prefs.smsNumber = it }
            cfg.getLong("offlineThresholdMin")?.let { prefs.offlineThresholdMin = it.toInt() }
        }.onFailure { L.w("deviceConfig pull failed", it) }
        runCatching {
            val d = Paths.schedule(fs, ownerId).get(Source.SERVER).await()
            prefs.schedule = if (d.exists()) com.onsite.app.schedule.TrackingSchedule.fromMap(d.data) else com.onsite.app.schedule.TrackingSchedule()
        }.onFailure { L.w("schedule pull failed", it) }
        return true
    }

    /** Copies the supervisor PIN to the owner (write-only for this phone; see firestore.rules). */
    suspend fun uploadPin(pin: String) {
        if (!FirebaseProvider.available) return // debug build without a server
        val fs = FirebaseProvider.requireDb()
        val ownerId = prefs.ownerId ?: error("Not linked")
        val workerId = prefs.workerId ?: error("Not linked")
        Paths.workerPin(fs, ownerId, workerId)
            .set(mapOf("pin" to pin, "updatedAt" to System.currentTimeMillis())).await()
    }

    private fun markUnpaired() {
        L.w("Device no longer paired on server")
        prefs.unpairedRemotely = true
    }

    /**
     * Debug-only local pairing used for previews when no Firebase project is
     * configured: creates a 150 m circular site around [center]. Not compiled
     * into behaviour of release builds.
     */
    suspend fun debugLocalPair(center: GeoPoint) {
        check(BuildConfig.DEBUG && !FirebaseProvider.available)
        val site = SiteEntity(
            id = "local-site", ownerId = "local-owner", name = "Demo Site", type = SiteType.CIRCLE,
            centerLat = center.lat, centerLng = center.lng, radiusM = 150.0, bufferM = 20.0,
            polygon = emptyList(), shiftStartMin = 0, shiftEndMin = 0, updatedAt = System.currentTimeMillis(),
        )
        db.siteDao().upsert(site)
        prefs.ownerId = "local-owner"
        prefs.workerId = "local-worker"
        prefs.workerName = "Demo Worker"
        prefs.siteId = site.id
    }
}
