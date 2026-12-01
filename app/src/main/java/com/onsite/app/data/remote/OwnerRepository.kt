package com.onsite.app.data.remote

import android.content.Context
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.messaging.FirebaseMessaging
import com.onsite.app.core.L
import com.onsite.app.core.SecurePrefs
import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertType
import com.onsite.app.data.local.OnSiteDatabase
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.WorkerEntity
import com.onsite.app.data.local.trackingSetting
import com.onsite.app.notifications.OwnerAlerts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.UUID

/**
 * Owner-side data access. Firestore snapshot listeners mirror the owner's
 * sites/workers/alerts into Room; the UI only ever observes Room, so the
 * dashboard keeps working (read-only) when offline. In demo mode every write
 * goes to Room only.
 */
class OwnerRepository(
    private val context: Context,
    private val db: OnSiteDatabase,
    private val prefs: SecurePrefs,
) {
    private val listeners = mutableListOf<ListenerRegistration>()

    val isDemo: Boolean get() = prefs.demoMode

    val ownerId: String?
        get() = if (isDemo) DEMO_OWNER else FirebaseProvider.auth()?.currentUser?.uid

    val ownerEmail: String? get() = if (isDemo) "demo@onsite.local" else FirebaseProvider.auth()?.currentUser?.email

    val isSignedIn: Boolean get() = ownerId != null

    // ---------------- auth (email + password; free "forgot password" recovery) ----------------

    suspend fun signIn(email: String, password: String) {
        try {
            FirebaseProvider.requireAuth().signInWithEmailAndPassword(email.trim(), password).await()
        } catch (e: FirebaseNetworkException) {
            throw IllegalArgumentException("No internet connection. Check your network and try again.", e)
        } catch (e: FirebaseAuthException) {
            throw IllegalArgumentException("Email or password is wrong. Tap \"Forgot password\" to reset it.", e)
        }
        prefs.lastOwnerEmail = email.trim()
        ensureOwnerDoc()
    }

    suspend fun register(email: String, password: String) {
        try {
            FirebaseProvider.requireAuth().createUserWithEmailAndPassword(email.trim(), password).await()
        } catch (e: FirebaseNetworkException) {
            throw IllegalArgumentException("No internet connection. Check your network and try again.", e)
        } catch (e: FirebaseAuthException) {
            throw IllegalArgumentException(e.message ?: "Couldn't create the account.", e)
        }
        prefs.lastOwnerEmail = email.trim()
        ensureOwnerDoc()
    }

    /** Sends a free password-reset email (Firebase handles the email). */
    suspend fun sendPasswordReset(email: String) {
        FirebaseProvider.requireAuth().sendPasswordResetEmail(email.trim()).await()
    }

    private suspend fun ensureOwnerDoc() {
        val fs = FirebaseProvider.requireDb()
        val user = FirebaseProvider.requireAuth().currentUser ?: return
        Paths.owner(fs, user.uid).set(
            mapOf("email" to user.email, "lastLoginAt" to System.currentTimeMillis()),
            SetOptions.merge(),
        ).await()
        registerFcmToken()
    }

    suspend fun registerFcmToken(token: String? = null) {
        if (isDemo) return
        val fs = FirebaseProvider.db() ?: return
        val uid = ownerId ?: return
        runCatching {
            val t = token ?: FirebaseMessaging.getInstance().token.await()
            Paths.owner(fs, uid).set(mapOf("fcmTokens" to FieldValue.arrayUnion(t)), SetOptions.merge()).await()
        }.onFailure { L.w("FCM token registration failed", it) }
    }

    suspend fun signOut() {
        stopSync()
        if (!isDemo) FirebaseProvider.auth()?.signOut()
        prefs.demoMode = false
        clearLocalCache()
    }

    suspend fun clearLocalCache() = withContext(Dispatchers.IO) { db.clearAllTables() }

    // ---------------- realtime mirror ----------------

    fun startSync(scope: CoroutineScope) {
        if (isDemo || listeners.isNotEmpty()) return
        val fs = FirebaseProvider.db() ?: return
        val uid = ownerId ?: return

        listeners += Paths.sites(fs, uid).addSnapshotListener { snap, err ->
            if (err != null) { L.w("sites listener", err); return@addSnapshotListener }
            val sites = snap?.documents?.mapNotNull { Mappers.siteFromDoc(uid, it) } ?: return@addSnapshotListener
            scope.launch { db.siteDao().replaceAll(sites) }
        }
        listeners += Paths.workers(fs, uid).addSnapshotListener { snap, err ->
            if (err != null) { L.w("workers listener", err); return@addSnapshotListener }
            val workers = snap?.documents?.mapNotNull { Mappers.workerFromDoc(uid, it) } ?: return@addSnapshotListener
            scope.launch { db.workerDao().replaceAll(workers) }
        }
        listeners += Paths.alerts(fs, uid)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(ALERT_WINDOW.toLong())
            .addSnapshotListener { snap, err ->
                if (err != null) { L.w("alerts listener", err); return@addSnapshotListener }
                snap ?: return@addSnapshotListener
                val alerts = snap.documents.mapNotNull { Mappers.alertFromDoc(uid, it) }
                val fresh = if (snap.metadata.isFromCache) emptyList() else snap.documentChanges
                    .filter { it.type == DocumentChange.Type.ADDED }
                    .mapNotNull { Mappers.alertFromDoc(uid, it.document) }
                scope.launch {
                    mergeAlerts(alerts)
                    notifyNewAlerts(fresh)
                }
            }
    }

    /**
     * Asks a worker's phone (or every paired phone when [workerId] is null) for a fresh
     * location right now instead of waiting for the 10-minute cycle. It is a field on the
     * worker's Firestore doc that the phone's tracking service watches; nothing is shown
     * on the worker's screen. Demo mode has nothing to ask.
     */
    suspend fun requestLiveLocation(workerId: String?) {
        if (isDemo) return
        val fs = FirebaseProvider.requireDb()
        val uid = ownerId ?: return
        val ids = if (workerId != null) listOf(workerId)
                  else withContext(Dispatchers.IO) { db.workerDao().all().filter { it.deviceUid != null }.map { it.id } }
        val now = System.currentTimeMillis()
        ids.forEach { Paths.workers(fs, uid).document(it).update("locateRequestAt", now).await() }
    }

    /** Next time the worker opens OnSite it shows the "Update available" pop-up, even if it was dismissed before. */
    suspend fun askToUpdate(workerId: String) {
        if (isDemo) return
        val fs = FirebaseProvider.requireDb()
        val uid = ownerId ?: return
        Paths.workers(fs, uid).document(workerId).update("updatePushAt", System.currentTimeMillis()).await()
    }

    data class TrailPoint(val lat: Double, val lng: Double, val at: Long)

    /** Where a worker went since [sinceMs], oldest first (only near-border and outside points are stored). */
    suspend fun trail(workerId: String, sinceMs: Long): List<TrailPoint> {
        if (isDemo) return emptyList()
        val fs = FirebaseProvider.requireDb()
        val uid = ownerId ?: return emptyList()
        return Paths.locations(fs, uid, workerId)
            .whereGreaterThanOrEqualTo("recordedAt", sinceMs).orderBy("recordedAt", Query.Direction.ASCENDING)
            .limit(1500).get().await().documents.mapNotNull {
                val lat = it.getDouble("lat") ?: return@mapNotNull null
                val lng = it.getDouble("lng") ?: return@mapNotNull null
                TrailPoint(lat, lng, it.getLong("recordedAt") ?: return@mapNotNull null)
            }
    }

    /** Asks the worker's phone to report about every 30 s for [minutes] (it stops by itself afterwards). */
    suspend fun followLive(workerId: String, minutes: Int = 15) {
        if (isDemo) return
        val fs = FirebaseProvider.requireDb()
        val uid = ownerId ?: return
        val now = System.currentTimeMillis()
        Paths.workers(fs, uid).document(workerId)
            .update(mapOf("liveUntil" to now + minutes * 60_000L, "locateRequestAt" to now)).await()
    }

    /**
     * The owner's per-worker tracking switch for one or more workers. Saved on each worker's document, which
     * that phone already watches, so it applies within seconds. Switching on also asks for a fresh location
     * so the map is current straight away.
     */
    suspend fun setWorkerTracking(workerIds: List<String>, setting: com.onsite.app.schedule.WorkerTracking) {
        if (workerIds.isEmpty()) return
        val now = System.currentTimeMillis()
        val local = withContext(Dispatchers.IO) { db.workerDao().all() }.filter { it.id in workerIds }
        if (!isDemo) {
            val fs = FirebaseProvider.requireDb()
            val uid = ownerId ?: return
            val fields = buildMap<String, Any> {
                put("tracking", setting.name)
                put("trackingChangedAt", now)
                if (setting != com.onsite.app.schedule.WorkerTracking.OFF) put("locateRequestAt", now)
            }
            // A batch holds at most 500 writes.
            workerIds.chunked(450).forEach { chunk ->
                fs.batch().apply { chunk.forEach { update(Paths.workers(fs, uid).document(it), fields) } }.commit().await()
            }
        }
        db.workerDao().upsertAll(local.map { it.copy(tracking = setting.name, trackingChangedAt = now) })
    }

    /**
     * A worker phone with no data texted its position (see [com.onsite.app.sms.SmsLocationCodec]): show it on the
     * map. Only for a worker that belongs to this owner, and only if it is newer than what the map already has.
     * The server copy is updated too (queued by Firestore if the owner is offline as well). Returns true if used.
     */
    suspend fun applySmsLocation(p: com.onsite.app.sms.SmsLocationCodec.Parsed): Boolean {
        if (isDemo) return false
        val uid = ownerId ?: return false
        val w = withContext(Dispatchers.IO) { db.workerDao().get(p.workerId) } ?: return false
        if (w.ownerId != uid || w.deviceUid == null) return false
        if (p.atMs <= (w.lastUpdate ?: 0L)) return false
        withContext(Dispatchers.IO) {
            db.workerDao().upsert(
                w.copy(lastLat = p.lat, lastLng = p.lng, lastUpdate = p.atMs, lastBattery = p.battery, lastAccuracyM = null, lastSmsAt = p.atMs),
            )
        }
        // Not awaited on purpose: offline, Firestore keeps the write and sends it when the owner is back online.
        runCatching {
            FirebaseProvider.db()?.let { fs ->
                Paths.workers(fs, uid).document(w.id).update(
                    mapOf("lastLat" to p.lat, "lastLng" to p.lng, "lastUpdate" to p.atMs, "lastBattery" to p.battery, "lastSmsAt" to p.atMs),
                )
            }
        }.onFailure { L.w("SMS location: server copy failed", it) }
        L.i("Location by SMS applied for ${w.name}")
        return true
    }

    private val massMovement = MassMovementDetector()

    /** Two or more workers crossing out together is a possible escape: one red alert for the owner. */
    private suspend fun checkGroupCrossing(alerts: List<AlertEventEntity>) {
        val uid = ownerId ?: return
        val hit = massMovement.onAlerts(alerts, System.currentTimeMillis()) ?: return
        val alert = AlertEventEntity(
            id = UUID.randomUUID().toString(), ownerId = uid, workerId = null, workerName = "Multiple workers",
            siteId = null, type = AlertType.MASS_MOVEMENT, severity = AlertType.MASS_MOVEMENT.severity,
            message = "${hit.workerIds.size} workers crossed out of the site zone at about the same time: ${hit.names.joinToString(", ")}",
            createdAt = System.currentTimeMillis(), synced = true,
        )
        db.alertDao().upsertAll(listOf(alert))
        OwnerAlerts.deliver(context, listOf(alert))
    }

    fun stopSync() {
        listeners.forEach { it.remove() }
        listeners.clear()
    }

    /** Pull-to-refresh: force a round trip to the server. */
    suspend fun refresh() {
        if (isDemo) return
        val fs = FirebaseProvider.requireDb()
        val uid = ownerId ?: return
        val sites = Paths.sites(fs, uid).get(Source.SERVER).await().documents.mapNotNull { Mappers.siteFromDoc(uid, it) }
        val workers = Paths.workers(fs, uid).get(Source.SERVER).await().documents.mapNotNull { Mappers.workerFromDoc(uid, it) }
        val alerts = Paths.alerts(fs, uid).orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(50).get(Source.SERVER).await().documents.mapNotNull { Mappers.alertFromDoc(uid, it) }
        db.siteDao().replaceAll(sites)
        db.workerDao().replaceAll(workers)
        mergeAlerts(alerts)
    }

    /** Keep "read" sticky: a locally-read alert stays read even if the server copy lags. */
    private suspend fun mergeAlerts(all: List<AlertEventEntity>) {
        val dismissed = com.onsite.app.core.AppGraph.prefs.dismissedAlertIds
        val remote = all.filter { it.id !in dismissed }
        if (remote.isEmpty()) return
        val locallyRead = db.alertDao().readIdsAmong(remote.map { it.id }).toSet()
        db.alertDao().upsertAll(remote.map { if (it.id in locallyRead) it.copy(read = true) else it })
    }

    suspend fun notifyNewAlerts(alerts: List<AlertEventEntity>) {
        checkGroupCrossing(alerts)
        // Not a "newer than the last one" time check: workers' phone clocks can be wrong, which used to hide alerts.
        // Each alert id is shown once (OwnerAlerts keeps the list), and only the last 48 h of unread ones count.
        val cutoff = System.currentTimeMillis() - 48 * 60 * 60_000L
        val dismissed = com.onsite.app.core.AppGraph.prefs.dismissedAlertIds
        val toShow = alerts.filter { it.id !in dismissed && !it.read && it.createdAt > cutoff }.sortedBy { it.createdAt }
            .let { if (it.size > 6) it.takeLast(6) else it } // never a flood after a long gap
        if (toShow.isEmpty()) return
        OwnerAlerts.deliver(context, toShow)
    }

    // ---------------- background alert watch (OwnerAlertService) ----------------

    private var alertWatch: ListenerRegistration? = null

    /** Alerts-only listener used while the app is closed. Idempotent. */
    @Synchronized
    fun watchAlerts(scope: CoroutineScope) {
        if (isDemo || alertWatch != null) return
        val fs = FirebaseProvider.db() ?: return
        val uid = ownerId ?: return
        // Only alerts created from now on (minus a small skew allowance) — the poll worker covers older gaps.
        alertWatch = Paths.alerts(fs, uid).orderBy("createdAt", Query.Direction.DESCENDING).limit(50)
            .addSnapshotListener { snap, err ->
                if (err != null) { L.w("alert watch", err); return@addSnapshotListener }
                snap ?: return@addSnapshotListener
                if (snap.metadata.isFromCache) return@addSnapshotListener
                val fresh = snap.documents.mapNotNull { Mappers.alertFromDoc(uid, it) }
                if (fresh.isNotEmpty()) scope.launch { mergeAlerts(fresh); notifyNewAlerts(fresh) }
            }
    }

    @Synchronized
    fun stopWatchingAlerts() {
        alertWatch?.remove()
        alertWatch = null
    }

    /** Used by the periodic background worker when the app isn't open. */
    suspend fun pollNewAlerts() {
        if (isDemo) return
        val fs = FirebaseProvider.db() ?: return
        val uid = ownerId ?: return
        val docs = Paths.alerts(fs, uid).orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(50).get(Source.SERVER).await().documents
        val alerts = docs.mapNotNull { Mappers.alertFromDoc(uid, it) }
        mergeAlerts(alerts)
        notifyNewAlerts(alerts)
        runCatching { checkSilentWorkers() }.onFailure { L.w("silent check failed", it) }
    }

    /**
     * Phones that fall silent (switched off, no signal, battery dead, app stopped) cannot report that
     * themselves, so the owner's side watches for it: a worker whose last update is older than the
     * offline limit gets one alert per silence. Written to Firestore so every owner device sees it.
     */
    suspend fun checkSilentWorkers() {
        if (isDemo) return
        val fs = FirebaseProvider.db() ?: return
        val uid = ownerId ?: return
        val now = System.currentTimeMillis()
        val schedule = prefs.schedule
        // Outside tracking hours (or while the owner switched a worker off) phones are quiet on purpose: not
        // "offline". Skip the server read entirely when nobody can be tracking right now.
        val anyAlwaysOn = withContext(Dispatchers.IO) { db.workerDao().all() }
            .any { it.trackingSetting == com.onsite.app.schedule.WorkerTracking.ON }
        if (!schedule.isActive(now) && !anyAlwaysOn) return
        val workers = Paths.workers(fs, uid).get(Source.SERVER).await().documents
            .mapNotNull { Mappers.workerFromDoc(uid, it) }
            .filter { it.deviceUid != null && it.lastUpdate != null && schedule.isActiveFor(it.trackingSetting, now) }
        val done = prefs.silentAlerted.toMutableSet()
        val fresh = mutableListOf<AlertEventEntity>()
        for (w in workers) {
            val last = w.lastUpdate ?: continue
            val limit = maxOf(prefs.offlineThresholdMin, (w.intervalMin ?: 10) * 3)
            // Just switched back on by the owner: give the phone the normal time to report before calling it silent.
            val ageMin = (now - maxOf(last, w.trackingChangedAt ?: 0L)) / 60_000L
            val key = "${w.id}:$last"
            if (ageMin < limit || key in done) continue
            fresh += AlertEventEntity(
                id = "offline-${w.id}-$last", ownerId = uid, workerId = w.id, workerName = w.name, siteId = w.siteId,
                type = AlertType.DEVICE_OFFLINE, severity = AlertType.DEVICE_OFFLINE.severity,
                message = "${w.name}: no signal for ${if (ageMin < 120) "$ageMin min" else "${ageMin / 60} h"}. " +
                    "The phone may be off, out of signal or the app was stopped.",
                createdAt = now, lat = w.lastLat, lng = w.lastLng,
            )
            done += key
        }
        if (fresh.isEmpty()) return
        fresh.forEach { Paths.alerts(fs, uid).document(it.id).set(Mappers.alertToMap(it), SetOptions.merge()).await() }
        prefs.silentAlerted = done
        mergeAlerts(fresh)
        OwnerAlerts.deliver(context, fresh)
    }

    // ---------------- sites ----------------

    suspend fun saveSite(site: SiteEntity): SiteEntity {
        val uid = ownerId ?: error("Not signed in")
        val s = site.copy(
            id = site.id.ifBlank { UUID.randomUUID().toString() },
            ownerId = uid,
            updatedAt = System.currentTimeMillis(),
        )
        db.siteDao().upsert(s) // optimistic: UI updates immediately
        if (!isDemo) Paths.sites(FirebaseProvider.requireDb(), uid).document(s.id).set(Mappers.siteToMap(s)).await()
        return s
    }

    /** Deletes the site on the server first (so a refused delete never leaves the phone out of step), and
     *  unassigns its workers so their phones stop checking against a site that no longer exists. */
    suspend fun deleteSite(siteId: String) {
        val uid = ownerId ?: return
        val assigned = db.workerDao().all().filter { it.siteId == siteId }
        if (!isDemo) {
            val fs = FirebaseProvider.requireDb()
            fs.batch().apply {
                assigned.forEach { update(Paths.workers(fs, uid).document(it.id), mapOf("siteId" to null)) }
                delete(Paths.sites(fs, uid).document(siteId))
            }.commit().await()
        }
        if (assigned.isNotEmpty()) db.workerDao().upsertAll(assigned.map { it.copy(siteId = null) })
        db.siteDao().delete(siteId)
    }

    // ---------------- workers ----------------

    suspend fun addWorker(name: String, phone: String, siteId: String?): WorkerEntity {
        val uid = ownerId ?: error("Not signed in")
        val workerId = UUID.randomUUID().toString()
        val number = 101 + (db.workerDao().count())
        val code = PairingCodes.generate(number)
        val w = WorkerEntity(id = workerId, ownerId = uid, name = name.trim(), phone = phone.trim(), siteId = siteId, pairingCode = code)
        if (!isDemo) {
            val fs = FirebaseProvider.requireDb()
            fs.batch().apply {
                set(Paths.workers(fs, uid).document(workerId), mapOf(
                    "name" to w.name, "phone" to w.phone, "siteId" to siteId,
                    "pairingCode" to code, "deviceUid" to null, "createdAt" to System.currentTimeMillis(),
                ))
                set(Paths.pairingCode(fs, code), mapOf(
                    "ownerId" to uid, "workerId" to workerId, "createdAt" to System.currentTimeMillis(),
                ))
            }.commit().await()
        }
        db.workerDao().upsert(w)
        return w
    }

    /** The PIN the worker's phone uploaded, or null if none yet / demo mode. */
    suspend fun workerPin(workerId: String): String? {
        val uid = ownerId ?: return null
        if (isDemo) return null
        return Paths.workerPin(FirebaseProvider.requireDb(), uid, workerId).get().await().getString("pin")
    }

    suspend fun updateWorker(worker: WorkerEntity, name: String, phone: String, siteId: String?) {
        val uid = ownerId ?: return
        val updated = worker.copy(name = name.trim(), phone = phone.trim(), siteId = siteId)
        db.workerDao().upsert(updated)
        if (!isDemo) Paths.workers(FirebaseProvider.requireDb(), uid).document(worker.id)
            .update(mapOf("name" to updated.name, "phone" to updated.phone, "siteId" to siteId)).await()
    }

    /** Issues a new code and releases the old phone (e.g. worker got a new device). */
    suspend fun regeneratePairingCode(worker: WorkerEntity): String {
        val uid = ownerId ?: error("Not signed in")
        val number = worker.pairingCode?.substring(3, 6)?.toIntOrNull() ?: 100
        val code = PairingCodes.generate(number)
        if (!isDemo) {
            val fs = FirebaseProvider.requireDb()
            fs.batch().apply {
                worker.pairingCode?.let { delete(Paths.pairingCode(fs, it)) }
                worker.deviceUid?.let { delete(Paths.devices(fs, uid).document(it)) }
                update(Paths.workers(fs, uid).document(worker.id), mapOf(
                    "pairingCode" to code, "deviceUid" to null, "pairedAt" to null, "claimCode" to null,
                ))
                set(Paths.pairingCode(fs, code), mapOf("ownerId" to uid, "workerId" to worker.id, "createdAt" to System.currentTimeMillis()))
            }.commit().await()
        }
        db.workerDao().upsert(worker.copy(pairingCode = code, deviceUid = null, pairedAt = null))
        return code
    }

    /**
     * Logs the worker's phone out without deleting the worker: the phone stops tracking and returns
     * to its start screen. The pairing code stays valid, so they can sign in again with it.
     */
    suspend fun logoutWorker(worker: WorkerEntity) {
        val uid = ownerId ?: return
        if (!isDemo) {
            val fs = FirebaseProvider.requireDb()
            fs.batch().apply {
                worker.deviceUid?.let { delete(Paths.devices(fs, uid).document(it)) }
                update(Paths.workers(fs, uid).document(worker.id), mapOf("deviceUid" to null, "pairedAt" to null, "claimCode" to null))
            }.commit().await()
        }
        db.workerDao().upsert(worker.copy(deviceUid = null, pairedAt = null))
    }

    suspend fun removeWorker(worker: WorkerEntity) {
        val uid = ownerId ?: return
        db.workerDao().delete(worker.id)
        if (isDemo) return
        val fs = FirebaseProvider.requireDb()
        // Client-side recursive delete of the location history (no Cloud Functions on Spark).
        val locs = Paths.locations(fs, uid, worker.id)
        while (true) {
            val page = locs.limit(400).get().await()
            if (page.isEmpty) break
            fs.batch().apply { page.documents.forEach { delete(it.reference) } }.commit().await()
        }
        fs.batch().apply {
            worker.pairingCode?.let { delete(Paths.pairingCode(fs, it)) }
            worker.deviceUid?.let { delete(Paths.devices(fs, uid).document(it)) }
            delete(Paths.workers(fs, uid).document(worker.id))
        }.commit().await()
    }

    // ---------------- alerts ----------------

    suspend fun markAllAlertsRead() {
        val uid = ownerId ?: return
        val unread = db.alertDao().unreadIds()
        db.alertDao().markAllRead()
        unread.forEach { com.onsite.app.notifications.Notifications.cancelOwnerAlert(context, it) }
        if (isDemo || unread.isEmpty()) return
        val fs = FirebaseProvider.db() ?: return
        runCatching {
            unread.chunked(400).forEach { chunk ->
                fs.batch().apply { chunk.forEach { update(Paths.alerts(fs, uid).document(it), "read", true) } }.commit().await()
            }
        }.onFailure { L.w("markAllAlertsRead remote failed", it) }
    }

    /** Removes alerts from this phone (and the server), and clears their status-bar notifications. */
    suspend fun deleteAlerts(ids: List<String>) {
        if (ids.isEmpty()) return
        com.onsite.app.core.AppGraph.prefs.dismissedAlertIds = com.onsite.app.core.AppGraph.prefs.dismissedAlertIds + ids
        ids.forEach { db.alertDao().delete(it); com.onsite.app.notifications.Notifications.cancelOwnerAlert(context, it) }
        if (isDemo) return
        val fs = FirebaseProvider.db() ?: return
        val uid = ownerId ?: return
        runCatching {
            ids.chunked(400).forEach { chunk ->
                fs.batch().apply { chunk.forEach { delete(Paths.alerts(fs, uid).document(it)) } }.commit().await()
            }
        }.onFailure { L.w("deleteAlerts remote failed", it) }
    }

    suspend fun clearAlerts() = deleteAlerts(db.alertDao().allIds())

    suspend fun markAlertRead(id: String) {
        db.alertDao().markRead(id)
        com.onsite.app.notifications.Notifications.cancelOwnerAlert(context, id)
        if (isDemo || id.startsWith("test-")) return
        val fs = FirebaseProvider.db() ?: return
        val uid = ownerId ?: return
        runCatching { Paths.alerts(fs, uid).document(id).update("read", true).await() }
            .onFailure { L.w("markAlertRead remote failed", it) }
    }

    /** Owner-generated alert (e.g. device offline). Deterministic id → idempotent.
     *  [remote] = false keeps the alert on this phone only (used for "Send test alert"). */
    suspend fun raiseOwnerAlert(alert: AlertEventEntity, remote: Boolean = true) {
        if (db.alertDao().exists(alert.id)) return
        db.alertDao().upsertAll(listOf(alert.copy(synced = true)))
        OwnerAlerts.deliver(context, listOf(alert))
        if (isDemo || !remote) return
        val fs = FirebaseProvider.db() ?: return
        val uid = ownerId ?: return
        runCatching {
            Paths.alerts(fs, uid).document(alert.id).set(Mappers.alertToMap(alert), SetOptions.merge()).await()
        }.onFailure { L.w("raiseOwnerAlert remote failed", it) }
    }

    // ---------------- device config ----------------

    data class DeviceConfig(val smsNumber: String, val offlineThresholdMin: Int)

    suspend fun loadDeviceConfig(): DeviceConfig {
        val local = DeviceConfig(prefs.smsNumber.orEmpty(), prefs.offlineThresholdMin)
        if (isDemo) return local
        val fs = FirebaseProvider.db() ?: return local
        val uid = ownerId ?: return local
        return runCatching {
            val d = Paths.deviceConfig(fs, uid).get().await()
            DeviceConfig(
                d.getString("smsNumber") ?: local.smsNumber,
                d.getLong("offlineThresholdMin")?.toInt() ?: local.offlineThresholdMin,
            ).also { prefs.smsNumber = it.smsNumber; prefs.offlineThresholdMin = it.offlineThresholdMin }
        }.getOrDefault(local)
    }

    suspend fun saveDeviceConfig(cfg: DeviceConfig) {
        prefs.smsNumber = cfg.smsNumber
        prefs.offlineThresholdMin = cfg.offlineThresholdMin
        if (isDemo) return
        val uid = ownerId ?: return
        Paths.deviceConfig(FirebaseProvider.requireDb(), uid).set(
            mapOf("smsNumber" to cfg.smsNumber, "offlineThresholdMin" to cfg.offlineThresholdMin),
        ).await()
    }

    // ---------------- tracking hours ----------------

    suspend fun loadSchedule(): com.onsite.app.schedule.TrackingSchedule {
        val local = prefs.schedule
        if (isDemo) return local
        val fs = FirebaseProvider.db() ?: return local
        val uid = ownerId ?: return local
        return runCatching {
            val d = Paths.schedule(fs, uid).get().await()
            if (d.exists()) com.onsite.app.schedule.TrackingSchedule.fromMap(d.data).also { prefs.schedule = it } else local
        }.getOrDefault(local)
    }

    /** Saved on the server for every worker phone; they pick it up within a few minutes. */
    suspend fun saveSchedule(s: com.onsite.app.schedule.TrackingSchedule) {
        prefs.schedule = s
        if (isDemo) return
        val uid = ownerId ?: return
        Paths.schedule(FirebaseProvider.requireDb(), uid).set(s.toMap()).await()
    }

    companion object {
        /** Owner email pre-filled on the sign-in screen (password is never stored in code). */
        const val DEFAULT_OWNER_EMAIL = "voletikethan120@gmail.com"
        const val DEMO_OWNER = "demo-owner"
        const val ALERT_WINDOW = 300
    }
}
