package com.onsite.app.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.onsite.app.BuildConfig
import com.onsite.app.core.AppGraph
import com.onsite.app.core.DeviceStatus
import com.onsite.app.core.L
import com.onsite.app.core.Role
import com.onsite.app.data.local.AlertType
import com.onsite.app.data.local.LocationEventEntity
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.ZoneStatus
import com.onsite.app.geo.GeofenceMath
import com.onsite.app.notifications.Notifications
import com.onsite.app.sync.SyncScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Foreground "location" service that owns the sampling loop.
 *
 * Cadence: one balanced-accuracy fix every 10 min (20–30 min when battery
 * < 20 % and not charging). The coroutine loop drives sampling while the CPU
 * is awake; an AlarmManager heartbeat (setAndAllowWhileIdle) wakes us through
 * Doze. Both paths go through [sampleIfDue], which is mutex-guarded and
 * idempotent, so they never double-sample.
 *
 * WorkManager is deliberately NOT used for sampling (15-min floor); it only
 * flushes the outbox.
 */
class TrackingService : LifecycleService() {

    private val prefs get() = AppGraph.prefs
    private val outbox get() = AppGraph.db.outboxDao()
    private lateinit var locations: LocationProvider
    private lateinit var locationReminder: LocationReminder
    private val sampleLock = Mutex()
    private var loopJob: Job? = null
    private var locateListener: com.google.firebase.firestore.ListenerRegistration? = null
    private var scheduleListener: com.google.firebase.firestore.ListenerRegistration? = null

    private val providerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Location master switch toggled: check immediately, don't wait for the next tick.
            lifecycleScope.launch { checkLocationToggle() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        locations = LocationProvider(this)
        locationReminder = LocationReminder(
            scope = lifecycleScope,
            stillNeeded = {
                prefs.role == Role.WORKER && prefs.isPaired && !prefs.unpairedRemotely &&
                    !locations.isLocationEnabled()
            },
            show = { Notifications.showLocationReminder(this) },
            clear = { Notifications.cancelLocationReminder(this) },
        )
        startInForeground()
        ContextCompat.registerReceiver(
            this, providerReceiver, IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION).apply {
                addAction(LocationManager.MODE_CHANGED_ACTION)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        _running.value = true
        L.i("TrackingService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startInForeground() // must be called promptly after startForegroundService()

        if (prefs.role != Role.WORKER || !prefs.isPaired || prefs.unpairedRemotely) {
            L.w("TrackingService: not a paired worker device, stopping")
            stopSelf()
            return START_NOT_STICKY
        }
        lifecycleScope.launch { checkLocationToggle() }
        when (intent?.action) {
            ACTION_TICK -> lifecycleScope.launch { sampleIfDue(force = false) }
            ACTION_SAMPLE_NOW -> lifecycleScope.launch { sampleIfDue(force = true) }
            ACTION_BORDER -> {
                // Outside tracking hours a border crossing only sends one alert (no live mode, no trail).
                if (trackingOn()) {
                    prefs.borderLiveUntil = System.currentTimeMillis() + BORDER_LIVE_HOLD_MS
                    loopJob?.cancel()
                    loopJob = lifecycleScope.launch { loop() }
                }
                lifecycleScope.launch { sampleIfDue(force = true, source = Source.BORDER) }
            }
        }
        if (loopJob?.isActive != true) loopJob = lifecycleScope.launch { loop() }
        watchLiveRequests()
        startSoftWatch()
        if (intent?.action != ACTION_TICK) GeofenceManager.sync(this) // (re)arm the border rings; not on every 10-min tick
        HeartbeatScheduler.schedule(this, currentIntervalMs())
        // START_STICKY: if the OS kills us for memory, it recreates the service.
        return START_STICKY
    }

    override fun onDestroy() {
        locationReminder.stop()
        runCatching { unregisterReceiver(providerReceiver) }
        locateListener?.remove(); locateListener = null
        scheduleListener?.remove(); scheduleListener = null
        stopSoftWatch()
        _running.value = false
        L.w("TrackingService destroyed")
        super.onDestroy()
    }

    override fun onTimeout(startId: Int) {
        // Not applicable to the location FGS type, but required to be safe on API 35+.
        stopSelf()
    }

    private fun startInForeground() {
        val notification = Notifications.trackingNotification(this, statusText())
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, Notifications.TRACKING_ID, notification, type)
        } catch (e: Exception) {
            // e.g. SecurityException if location permission was revoked while we were down.
            L.e("startForeground failed", e)
            lifecycleScope.launch {
                if (prefs.lastPermissionOk) {
                    prefs.lastPermissionOk = false
                    AlertManager.raise(this@TrackingService, AlertType.PERMISSION_REVOKED, "Tracking could not start")
                }
                stopSelf()
            }
        }
    }

    /**
     * The owner can ask for a location right now (skipping the 10-minute wait) by stamping
     * `locateRequestAt` on this worker's Firestore doc. We take one fix and upload it, with no
     * notification, toast or sound. Stale requests (phone was off) and repeats are ignored.
     * Shift hours and permissions are still respected by [sample].
     */
    private fun watchLiveRequests() {
        if (locateListener != null) return
        val fs = com.onsite.app.data.remote.FirebaseProvider.db() ?: return
        val owner = prefs.ownerId ?: return
        val worker = prefs.workerId ?: return
        locateListener = com.onsite.app.data.remote.Paths.workers(fs, owner).document(worker)
            .addSnapshotListener { snap, err ->
                // Owner logged this worker out, re-paired the code or removed them. The rules then deny this
                // phone's read (deviceUid no longer matches / doc gone), so a denied read means "unlinked".
                val denied = (err as? com.google.firebase.firestore.FirebaseFirestoreException)?.code ==
                    com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
                val unlinked = denied || (snap != null && !snap.metadata.isFromCache &&
                    (!snap.exists() || snap.getString("deviceUid") != prefs.deviceUid))
                if (unlinked) {
                    L.w("Owner unlinked this phone; resetting")
                    val app = applicationContext
                    // Own scope: the reset stops this service, which would cancel lifecycleScope mid-way.
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                        com.onsite.app.data.remote.WorkerReset.perform(app)
                    }
                    return@addSnapshotListener
                }
                if (err != null || snap == null) return@addSnapshotListener
                // "Ask to update": try the silent update right away (the pop-up still shows when the app is opened).
                val push = snap.getLong("updatePushAt") ?: 0L
                if (push > prefs.updatePushHandledAt) {
                    prefs.updatePushAt = push
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                        runCatching { com.onsite.app.ui.UpdateController.autoUpdate(applicationContext, force = true) }
                    }
                }
                // The owner's per-worker switch (follow hours / always on / off): applied at once.
                val setting = com.onsite.app.schedule.WorkerTracking.from(snap.getString("tracking"))
                if (setting != prefs.workerTracking) {
                    prefs.workerTracking = setting
                    L.i("Owner set this worker's tracking to ${setting.name}")
                    loopJob?.cancel()
                    loopJob = lifecycleScope.launch { loop() }
                    HeartbeatScheduler.schedule(this, currentIntervalMs())
                }
                // "Follow live": the owner asked for a fix about every 30 s for a while (capped at 30 min).
                val nowMs = System.currentTimeMillis()
                val until = minOf(snap.getLong("liveUntil") ?: 0L, nowMs + MAX_FOLLOW_MS)
                if (until != prefs.liveUntil) {
                    prefs.liveUntil = until
                    if (until > nowMs) {
                        loopJob?.cancel()
                        loopJob = lifecycleScope.launch { loop() }
                        lifecycleScope.launch { sampleIfDue(force = true, source = Source.OWNER) }
                    }
                }
                val at = snap.getLong("locateRequestAt") ?: return@addSnapshotListener
                if (at <= prefs.lastLocateHandledAt) return@addSnapshotListener
                prefs.lastLocateHandledAt = at
                if (System.currentTimeMillis() - at > LIVE_REQUEST_MAX_AGE_MS) return@addSnapshotListener
                lifecycleScope.launch { sampleIfDue(force = true, source = Source.OWNER) }
            }
        watchSchedule(fs, owner)
    }

    /** The owner's tracking hours: applied the moment they change (the phone also re-reads them on every sync). */
    private fun watchSchedule(fs: com.google.firebase.firestore.FirebaseFirestore, owner: String) {
        if (scheduleListener != null) return
        scheduleListener = com.onsite.app.data.remote.Paths.schedule(fs, owner).addSnapshotListener { snap, err ->
            if (err != null || snap == null || snap.metadata.isFromCache && !snap.exists()) return@addSnapshotListener
            val new = if (snap.exists()) com.onsite.app.schedule.TrackingSchedule.fromMap(snap.data)
            else com.onsite.app.schedule.TrackingSchedule()
            if (new == prefs.schedule) return@addSnapshotListener
            prefs.schedule = new
            L.i("Tracking hours changed: ${new.summary()}")
            loopJob?.cancel()
            loopJob = lifecycleScope.launch { loop() }
            HeartbeatScheduler.schedule(this, currentIntervalMs())
        }
    }

    /**
     * "Soft" watch: the phone quietly follows its position with cheap, low-power updates (about every 2 min,
     * only when it has moved 40 m or more). The moment it gets near the site border, or crosses it, we don't
     * wait for the 10-minute check: we take a precise fix at once, send it to the owner, and stay in live mode
     * (a fix about every 30 s) until the worker is well away from the border again.
     */
    private var softCallback: com.google.android.gms.location.LocationCallback? = null

    @android.annotation.SuppressLint("MissingPermission")
    private fun startSoftWatch() {
        if (softCallback != null || !locations.hasPlayServices || !locations.hasForegroundPermission()) return
        val req = com.google.android.gms.location.LocationRequest.Builder(
            com.google.android.gms.location.Priority.PRIORITY_BALANCED_POWER_ACCURACY, SOFT_INTERVAL_MS,
        ).setMinUpdateDistanceMeters(SOFT_MIN_DISTANCE_M).setMinUpdateIntervalMillis(SOFT_INTERVAL_MS / 2).build()
        val cb = object : com.google.android.gms.location.LocationCallback() {
            override fun onLocationResult(result: com.google.android.gms.location.LocationResult) {
                result.lastLocation?.let { loc -> lifecycleScope.launch { onSoftFix(loc.latitude, loc.longitude) } }
            }
        }
        softCallback = cb
        runCatching {
            com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(this)
                .requestLocationUpdates(req, cb, android.os.Looper.getMainLooper())
        }.onFailure { L.w("soft watch failed", it); softCallback = null }
    }

    private fun stopSoftWatch() {
        val cb = softCallback ?: return
        softCallback = null
        runCatching { com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(cb) }
    }

    private suspend fun onSoftFix(lat: Double, lng: Double) {
        if (!trackingOn()) return // outside tracking hours only the border rings report (cheaper)
        val site = prefs.siteId?.let { AppGraph.db.siteDao().get(it) } ?: return
        val eval = site.evaluate(lat, lng)
        if (eval.distanceToBoundaryM > NEAR_BORDER_M) return
        val now = System.currentTimeMillis()
        val wasLive = now < prefs.borderLiveUntil
        prefs.borderLiveUntil = now + BORDER_LIVE_HOLD_MS
        if (!wasLive) {
            L.i("Near the site border: going live")
            loopJob?.cancel()
            loopJob = lifecycleScope.launch { loop() }
            sampleIfDue(force = true)
        }
    }

    private fun statusText(): String = "OnSite is active."

    private suspend fun loop() {
        while (lifecycleScope.isActive) {
            sampleIfDue(force = false)
            if (!trackingOn()) { delay(currentIntervalMs()); continue } // idle until tracking hours start
            val wait = (prefs.lastSampleAt + currentIntervalMs() - System.currentTimeMillis())
                .coerceIn(30_000L, currentIntervalMs())
            delay(wait)
        }
    }

    /**
     * Live mode: once the worker leaves the green zone the owner needs to see where they are. In the amber (L2) or
     * red (L3) zone we take a fix about every minute; beyond the outermost (red) line, at the border or while the owner
     * follows live, about every 30 s (every 2 min if the battery is nearly flat) until they are back inside.
     */
    /**
     * True during the owner's tracking hours or a "Track now" timer (unless the owner switched this worker off),
     * while the owner switched this worker to "Always on", or while the owner follows live.
     */
    private fun trackingOn(now: Long = System.currentTimeMillis()): Boolean =
        prefs.trackingActive(now) || now < prefs.liveUntil

    /** Past the outermost line, or outside a site that has no layers: the fastest live rate. */
    private fun isBeyond(): Boolean =
        prefs.lastLayer >= 4 || (prefs.lastLayer == 0 && prefs.lastZoneStatus == ZoneStatus.OUTSIDE.name)

    /** Out of the green zone but not yet past the red line (amber zone L2 or red zone L3): a fix every minute. */
    private fun isInOuterZones(): Boolean = prefs.lastLayer in 2..3

    private fun isLive(): Boolean = trackingOn() && (
        System.currentTimeMillis() < maxOf(prefs.liveUntil, prefs.borderLiveUntil) || isBeyond() || isInOuterZones())

    fun currentIntervalMs(): Long {
        val nowMs = System.currentTimeMillis()
        // Outside tracking hours: sleep until they start (checked at least every 30 min, never faster than 1 min).
        if (!trackingOn(nowMs)) return prefs.schedule.msUntilActiveFor(prefs.workerTracking, nowMs)
            .coerceIn(60_000L, OFF_HOURS_CHECK_MS)
        val b = DeviceStatus.battery(this)
        if (isLive()) {
            if (!b.charging && b.percent <= BATTERY_LOW) return LIVE_LOW_BATTERY_MS
            // Following live / at the border / beyond the red line: every 30 s. Only in the amber or red zone: every minute.
            val fast = System.currentTimeMillis() < maxOf(prefs.liveUntil, prefs.borderLiveUntil) || isBeyond()
            return if (fast) LIVE_INTERVAL_MS else ZONE_WATCH_INTERVAL_MS
        }
        return intervalMinutes(b.percent, b.charging) * 60_000L
    }

    /** Where a sample request came from. Outside tracking hours only the owner and the border rings may ask. */
    enum class Source { REGULAR, OWNER, BORDER }

    internal suspend fun sampleIfDue(force: Boolean, source: Source = Source.REGULAR) = sampleLock.withLock {
        val now = System.currentTimeMillis()
        val offHours = !trackingOn(now)
        val ownerAsked = force && source == Source.OWNER // "Locate now" always works, even outside tracking hours
        val borderAlertOnly = offHours && !ownerAsked && force && source == Source.BORDER &&
            prefs.schedule.borderAlertsFor(prefs.workerTracking)
        if (offHours && !ownerAsked && !borderAlertOnly) {
            HeartbeatScheduler.schedule(this, currentIntervalMs())
            return@withLock
        }
        val interval = currentIntervalMs()
        val due = prefs.lastSampleAt + interval - minOf(DUE_TOLERANCE_MS, interval / 2)
        if (!force && now < due) return@withLock

        val pm = getSystemService(PowerManager::class.java)
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OnSite:sample").apply { acquire(90_000L) }
        try {
            sample(now, borderOnly = borderAlertOnly)
        } catch (e: Exception) {
            L.e("sample failed", e)
        } finally {
            prefs.lastSampleAt = now
            HeartbeatScheduler.schedule(this, currentIntervalMs())
            if (wl.isHeld) wl.release()
        }
    }

    private suspend fun sample(now: Long, borderOnly: Boolean = false) {
        val battery = DeviceStatus.battery(this)
        if (!borderOnly) {
            checkPermission()
            checkSettingsDrift()
            checkLocationToggle()
            checkBattery(battery.percent, battery.charging)
            checkConnectivity(now)
        }

        val site: SiteEntity? = prefs.siteId?.let { AppGraph.db.siteDao().get(it) }
        if (!locations.hasForegroundPermission() || !locations.isLocationEnabled()) return

        val fix = locations.currentFix() ?: run {
            L.w("No fix this cycle")
            // Can't get a position for 30 min (indoors, weak signal, broken GPS): tell the owner once.
            if (prefs.noFixSince == 0L) prefs.noFixSince = now
            if (!prefs.noFixAlerted && now - prefs.noFixSince >= NO_FIX_ALERT_MS) {
                prefs.noFixAlerted = true
                AlertManager.raise(this, AlertType.LOCATION_UNAVAILABLE, "No location for ${(now - prefs.noFixSince) / 60_000L} min")
            }
            return
        }
        prefs.noFixSince = 0L
        prefs.noFixAlerted = false
        if (fix.mock != prefs.lastFixMock) {
            prefs.lastFixMock = fix.mock
            if (fix.mock) AlertManager.raise(this, AlertType.MOCK_LOCATION, "A fake-location app is active", fix.lat, fix.lng)
        }
        val eval = site?.evaluate(fix.lat, fix.lng)
        if (eval != null && eval.distanceToBoundaryM <= NEAR_BORDER_M) prefs.borderLiveUntil = now + BORDER_LIVE_HOLD_MS
        val zone = eval?.status?.toZone() ?: ZoneStatus.UNKNOWN

        if (borderOnly) {
            // Outside tracking hours: no location is stored or uploaded; only a crossing sends its one alert.
            val layer = site?.layerOf(fix.lat, fix.lng)
            if (layer != null) handleLayerTransition(layer, eval, fix) else handleZoneTransition(zone, eval, fix)
            return
        }
        outbox.enqueueLocation(
            LocationEventEntity(
                id = UUID.randomUUID().toString(),
                ownerId = prefs.ownerId ?: return,
                workerId = prefs.workerId ?: return,
                siteId = site?.id,
                lat = fix.lat, lng = fix.lng, accuracyM = fix.accuracyM, provider = fix.provider,
                battery = battery.percent, charging = battery.charging,
                zoneStatus = zone, distanceToBoundaryM = eval?.distanceToBoundaryM,
                recordedAt = now,
            )
        )
        val layer = site?.layerOf(fix.lat, fix.lng)
        if (layer != null) handleLayerTransition(layer, eval, fix) else handleZoneTransition(zone, eval, fix)
        if (isLive() && DeviceStatus.hasInternet(this)) {
            runCatching { com.onsite.app.sync.OutboxFlusher.flush() } // live: the owner should see each point now
        }
        // No internet: text the position to the owner so the map still updates (throttled inside).
        runCatching {
            com.onsite.app.sms.SmsAlertSender.sendLocationIfNoData(
                this, fix.lat, fix.lng, battery.percent,
                "${prefs.workerName ?: "Worker"} ${zone.name}", live = isLive(),
            )
        }.onFailure { L.w("location SMS failed", it) }
        SyncScheduler.requestImmediate(this)
    }

    /**
     * Sites with L2/L3 layers: one alert per layer change. Moving outwards into L2/L3
     * is a warning notification that names the layers crossed, going beyond the outermost
     * layer is critical (SMS-eligible), and coming back into L1 reports a return. Moving inwards between outer layers is silent.
     */
    /**
     * Stops alert spam when a worker stands right on a border (GPS wobble flips inside/outside).
     * A precise fix (25 m or better) is trusted at once; a less precise one must be seen twice in a row
     * (within 15 min) before the change counts. Live mode near the border takes a fix every 30 s, so that
     * second fix arrives quickly.
     */
    private fun changeConfirmed(newState: String, accuracyM: Float): Boolean {
        val now = System.currentTimeMillis()
        if (accuracyM <= PRECISE_FIX_M) { prefs.pendingState = ""; return true }
        if (prefs.pendingState == newState && now - prefs.pendingStateAt <= PENDING_WINDOW_MS) {
            prefs.pendingState = ""; return true
        }
        prefs.pendingState = newState; prefs.pendingStateAt = now
        return false
    }

    private suspend fun handleLayerTransition(layer: Int, eval: GeofenceMath.Evaluation?, fix: Fix) {
        val previous = prefs.lastLayer
        if (previous != 0 && layer != previous && !changeConfirmed("L$layer", fix.accuracyM)) return
        if (layer == previous) prefs.pendingState = ""
        prefs.lastLayer = layer
        prefs.lastZoneStatus = eval?.status?.toZone()?.name
        if (previous == 0 || previous == layer) return
        val dist = eval?.distanceToBoundaryM?.let { "%.0f m from site".format(it) }
        val crossed = "Crossed from L$previous into ${if (layer >= 4) "beyond L3" else "L$layer"}" + (dist?.let { " · $it" } ?: "")
        val type = when {
            layer == 1 -> AlertType.ZONE_ENTER
            layer < previous -> return
            layer == 2 -> AlertType.LAYER_2
            layer == 3 -> AlertType.LAYER_3
            else -> AlertType.BEYOND_LAYERS
        }
        AlertManager.raise(this, type, if (layer == 1) null else crossed, fix.lat, fix.lng)
    }

    private suspend fun handleZoneTransition(zone: ZoneStatus, eval: GeofenceMath.Evaluation?, fix: Fix) {
        val previous = prefs.lastZoneStatus?.let { runCatching { ZoneStatus.valueOf(it) }.getOrNull() }
        // Crossing the border (in or out) on a less precise fix must be seen twice in a row before it counts.
        if (previous != null && previous != ZoneStatus.UNKNOWN && zone != ZoneStatus.UNKNOWN && zone != previous &&
            (zone == ZoneStatus.OUTSIDE || previous == ZoneStatus.OUTSIDE) && !changeConfirmed(zone.name, fix.accuracyM)) return
        if (zone == previous) prefs.pendingState = ""
        prefs.lastLayer = 0
        prefs.lastZoneStatus = zone.name
        if (zone == ZoneStatus.UNKNOWN || previous == null || previous == ZoneStatus.UNKNOWN) return
        val dist = eval?.distanceToBoundaryM?.let { "%.0f m from site".format(it) }
        if (zone == ZoneStatus.OUTSIDE && previous != ZoneStatus.OUTSIDE) {
            AlertManager.raise(this, AlertType.ZONE_EXIT, dist, fix.lat, fix.lng)
        } else if (zone == ZoneStatus.INSIDE && previous == ZoneStatus.OUTSIDE) {
            AlertManager.raise(this, AlertType.ZONE_ENTER, null, fix.lat, fix.lng)
        }
    }

    private suspend fun checkPermission() {
        val ok = locations.hasForegroundPermission() && locations.hasBackgroundPermission()
        if (ok == prefs.lastPermissionOk) return
        prefs.lastPermissionOk = ok
        if (!ok) AlertManager.raise(this, AlertType.PERMISSION_REVOKED, "Location access is no longer 'Allow all the time'")
    }

    /** Tell the owner when the worker switches off the things that keep tracking and updates working. */
    private suspend fun checkSettingsDrift() {
        val updatesOk = com.onsite.app.update.UpdateChecker.canInstall(this)
        if (updatesOk != prefs.lastUpdatesOk) {
            prefs.lastUpdatesOk = updatesOk
            if (!updatesOk) AlertManager.raise(this, AlertType.UPDATES_BLOCKED)
        }
        val exempt = DeviceStatus.isIgnoringBatteryOptimizations(this)
        if (exempt != prefs.lastBatteryExempt) {
            prefs.lastBatteryExempt = exempt
            if (!exempt) AlertManager.raise(this, AlertType.BATTERY_RESTRICTED)
        }
    }

    private suspend fun checkLocationToggle() {
        if (prefs.role != Role.WORKER || !prefs.isPaired || prefs.unpairedRemotely) {
            locationReminder.stop()
            return
        }
        val enabled = locations.isLocationEnabled()
        locationReminder.update(enabled)
        if (enabled == prefs.lastLocationEnabled) return
        prefs.lastLocationEnabled = enabled
        if (enabled) {
            GeofenceManager.sync(this)
            // Don't wait for the next 10-minute tick or the owner alert upload. This still
            // respects tracking hours and the sample mutex.
            lifecycleScope.launch { sampleIfDue(force = true) }
        }
        AlertManager.raise(this, if (enabled) AlertType.GPS_ENABLED else AlertType.GPS_DISABLED)
    }

    private suspend fun checkBattery(percent: Int, charging: Boolean) {
        if (charging || percent > BATTERY_LOW) { prefs.batteryAlertLevel = 100; return }
        val threshold = if (percent <= BATTERY_CRITICAL) BATTERY_CRITICAL else BATTERY_LOW
        if (threshold < prefs.batteryAlertLevel) {
            prefs.batteryAlertLevel = threshold
            AlertManager.raise(
                this,
                if (threshold == BATTERY_CRITICAL) AlertType.BATTERY_CRITICAL else AlertType.BATTERY_LOW,
                "$percent%",
            )
        }
    }

    /** Device-side "offline > X min" — queued now, delivered when data returns. */
    private suspend fun checkConnectivity(now: Long) {
        if (DeviceStatus.hasInternet(this)) {
            prefs.offlineSince = 0L
            prefs.offlineAlerted = false
            return
        }
        if (prefs.offlineSince == 0L) prefs.offlineSince = now
        val offlineMin = (now - prefs.offlineSince) / 60_000L
        if (!prefs.offlineAlerted && offlineMin >= prefs.offlineThresholdMin) {
            prefs.offlineAlerted = true
            AlertManager.raise(this, AlertType.DEVICE_OFFLINE, "No data connection for $offlineMin min")
        }
    }

    companion object {
        const val ACTION_START = "${BuildConfig.APPLICATION_ID}.START"
        const val ACTION_TICK = "${BuildConfig.APPLICATION_ID}.TICK"
        const val ACTION_SAMPLE_NOW = "${BuildConfig.APPLICATION_ID}.SAMPLE_NOW"
        /** Sent by [GeofenceReceiver] when the worker reaches the site border. */
        const val ACTION_BORDER = "${BuildConfig.APPLICATION_ID}.BORDER"

        const val NORMAL_INTERVAL_MIN = 10
        const val LOW_BATTERY_INTERVAL_MIN = 20
        const val VERY_LOW_BATTERY_INTERVAL_MIN = 30
        const val BATTERY_LOW = 20
        const val BATTERY_CRITICAL = 10
        const val LIVE_INTERVAL_MS = 30_000L
        /** Worker is in the amber (L2) or red (L3) zone: a location about every minute. */
        const val ZONE_WATCH_INTERVAL_MS = 60_000L
        const val SOFT_INTERVAL_MS = 2 * 60_000L
        const val SOFT_MIN_DISTANCE_M = 40f
        /** Within this many metres of the site border (inside or outside) counts as "at the border". */
        const val NEAR_BORDER_M = 100.0
        const val BORDER_LIVE_HOLD_MS = 2 * 60_000L
        const val MAX_FOLLOW_MS = 30 * 60_000L
        const val LIVE_LOW_BATTERY_MS = 2 * 60_000L
        const val LIVE_REQUEST_MAX_AGE_MS = 15 * 60_000L
        private const val DUE_TOLERANCE_MS = 30_000L
        private const val OFF_HOURS_CHECK_MS = 30 * 60_000L
        private const val PRECISE_FIX_M = 25f
        private const val PENDING_WINDOW_MS = 15 * 60_000L
        private const val NO_FIX_ALERT_MS = 30 * 60_000L

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        /** < 20 %: 20 min; ≤ 10 %: 30 min; charging always uses the normal cadence. */
        fun intervalMinutes(batteryPercent: Int, charging: Boolean): Int = when {
            charging -> NORMAL_INTERVAL_MIN
            batteryPercent <= BATTERY_CRITICAL -> VERY_LOW_BATTERY_INTERVAL_MIN
            batteryPercent < BATTERY_LOW -> LOW_BATTERY_INTERVAL_MIN
            else -> NORMAL_INTERVAL_MIN
        }

        fun start(context: Context, action: String = ACTION_START): Boolean {
            val i = Intent(context, TrackingService::class.java).setAction(action)
            return try {
                ContextCompat.startForegroundService(context, i)
                true
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException (API 31+) when started from the
                // background without an exemption. The heartbeat alarm will retry.
                L.w("startForegroundService refused", e)
                false
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TrackingService::class.java))
            HeartbeatScheduler.cancel(context)
        }
    }
}

fun GeofenceMath.Status.toZone(): ZoneStatus = when (this) {
    GeofenceMath.Status.INSIDE -> ZoneStatus.INSIDE
    GeofenceMath.Status.NEAR_BOUNDARY -> ZoneStatus.NEAR_BOUNDARY
    GeofenceMath.Status.OUTSIDE -> ZoneStatus.OUTSIDE
}
