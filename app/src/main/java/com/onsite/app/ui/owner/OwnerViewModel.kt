package com.onsite.app.ui.owner

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onsite.app.core.AppGraph
import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertType
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.WorkerEntity
import com.onsite.app.data.local.trackingSetting
import com.onsite.app.data.remote.OwnerRepository
import com.onsite.app.schedule.WorkerTracking
import com.onsite.app.sms.PhoneNumbers
import com.onsite.app.notifications.OwnerAlertService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class OwnerViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = AppGraph.ownerRepository
    private val db = AppGraph.db
    private val prefs = AppGraph.prefs

    val sites: StateFlow<List<SiteEntity>> = db.siteDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val workers: StateFlow<List<WorkerEntity>?> = db.workerDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null) // null = still loading
    val alerts: StateFlow<List<AlertEventEntity>?> = db.alertDao().observeFeed()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val unreadCount: StateFlow<Int> = db.alertDao().observeUnreadCount()
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    private val offlineThreshold = MutableStateFlow(prefs.offlineThresholdMin)

    /** Re-evaluates every 30 s so "x min ago" and offline status stay current without any reads. */
    private val ticker = flow { while (true) { emit(System.currentTimeMillis()); delay(AUTO_REFRESH_MS) } }

    val statuses: StateFlow<List<WorkerStatus>?> =
        combine(workers, sites, ticker, offlineThreshold) { ws, ss, now, off ->
            ws?.let { list ->
                val byId = ss.associateBy { it.id }
                val schedule = prefs.schedule
                WorkerStatusCalculator.sortForAttention(
                    list.map {
                        val setting = it.trackingSetting
                        WorkerStatusCalculator.compute(
                            it, it.siteId?.let(byId::get), now, off,
                            offDuty = setting == WorkerTracking.AUTO && !schedule.isActive(now),
                            switchedOff = setting == WorkerTracking.OFF,
                        )
                    }
                )
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    val isDemo get() = repo.isDemo
    val email get() = repo.ownerEmail

    // Declared before init: init runs top to bottom, so a property declared later would still be null there.
    /** Newest published app version, to spot worker phones that haven't updated yet. */
    val latestVersion = MutableStateFlow<Int?>(null)

    init {
        loadLatestVersion()
        repo.startSync(viewModelScope)
        viewModelScope.launch { repo.loadDeviceConfig().let { offlineThreshold.value = it.offlineThresholdMin } }
        // Owner-side offline detection → one alert per offline episode (deterministic id).
        viewModelScope.launch {
            statuses.collect { list ->
                list?.filter { it.offline && it.worker.lastUpdate != null }?.forEach { s ->
                    val w = s.worker
                    repo.raiseOwnerAlert(
                        AlertEventEntity(
                            id = "offline-${w.id}-${w.lastUpdate}",
                            ownerId = w.ownerId, workerId = w.id, workerName = w.name, siteId = w.siteId,
                            type = AlertType.DEVICE_OFFLINE, severity = AlertType.DEVICE_OFFLINE.severity,
                            message = "${w.name}: ${s.reason}", createdAt = System.currentTimeMillis(),
                            lat = w.lastLat, lng = w.lastLng,
                        )
                    )
                }
            }
        }
    }

    override fun onCleared() {
        repo.stopSync()
        super.onCleared()
    }

    private fun launchAction(success: String? = null, block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
            success?.let { _messages.emit(it) }
        } catch (e: Exception) {
            _messages.emit(e.message ?: "Something went wrong")
        }
    }

    fun loadLatestVersion() { viewModelScope.launch { latestVersion.value = com.onsite.app.update.UpdateChecker.latestVersionCode() } }
    fun askToUpdate(w: WorkerEntity) = launchAction("Done. They will see an update pop-up the next time they open OnSite.") { repo.askToUpdate(w.id) }

    fun refresh() = viewModelScope.launch {
        _refreshing.value = true
        try { repo.refresh() } catch (e: Exception) { _messages.emit("Couldn't refresh: ${e.message}") }
        if (repo.isDemo) delay(600)
        _refreshing.value = false
    }

    fun saveSite(site: SiteEntity, onSaved: () -> Unit) = launchAction("Site saved") { repo.saveSite(site); onSaved() }
    fun deleteSite(id: String) = launchAction("Site deleted") { repo.deleteSite(id) }

    fun addWorker(name: String, phone: String, siteId: String?, onCreated: (WorkerEntity) -> Unit) =
        launchAction { onCreated(repo.addWorker(name, phone, siteId)) }

    fun updateWorker(w: WorkerEntity, name: String, phone: String, siteId: String?) =
        launchAction("Saved") { repo.updateWorker(w, name, phone, siteId) }

    fun regenerateCode(w: WorkerEntity) = launchAction("New code issued — the old phone is unlinked") { repo.regeneratePairingCode(w) }
    fun logoutWorker(w: WorkerEntity) = launchAction("${w.name} logged out. Their phone will return to the start screen.") { repo.logoutWorker(w) }
    fun removeWorker(w: WorkerEntity, onDone: () -> Unit) = launchAction("${w.name} removed") { repo.removeWorker(w); onDone() }
    fun markAllRead() = launchAction { repo.markAllAlertsRead() }

    suspend fun loadConfig() = repo.loadDeviceConfig()
    suspend fun loadWorkerPin(workerId: String): String? = runCatching { repo.workerPin(workerId) }.getOrNull()
    fun saveConfig(sms: String, offlineMin: Int) = launchAction("Settings saved") {
        val number = if (sms.isBlank()) "" else PhoneNumbers.normalize(sms) ?: error(BAD_NUMBER)
        repo.saveDeviceConfig(OwnerRepository.DeviceConfig(number, offlineMin))
        offlineThreshold.value = offlineMin
        _smsNumber.value = number
    }

    // Declared together with its init: init blocks run top to bottom.
    private val _smsNumber = MutableStateFlow<String?>(null)
    /** The owner's own mobile number that workers text to (null = still loading, "" = not set yet). */
    val smsNumber: StateFlow<String?> = _smsNumber
    init {
        viewModelScope.launch { _smsNumber.value = runCatching { repo.loadDeviceConfig().smsNumber }.getOrNull() ?: prefs.smsNumber.orEmpty() }
    }

    /** Saves just the owner's mobile number (start page); [done] gets null on success or a plain-language problem. */
    fun saveSmsNumber(raw: String, done: (String?) -> Unit) {
        val number = PhoneNumbers.normalize(raw)
        if (number == null) { done(BAD_NUMBER); return }
        viewModelScope.launch {
            try {
                val cfg = repo.loadDeviceConfig()
                kotlinx.coroutines.withTimeout(15_000L) { repo.saveDeviceConfig(cfg.copy(smsNumber = number)) }
                _smsNumber.value = number
                done(null)
            } catch (e: Exception) {
                done("Couldn't reach the server. Check the internet and try again.")
            }
        }
    }

    fun signOut(onDone: () -> Unit) = launchAction {
        repo.signOut()
        prefs.role = null
        OwnerAlertService.sync(AppGraph.appContext) // stops it
        onDone()
    }

    private val _liveAlerts = MutableStateFlow(prefs.ownerLiveAlerts)
    val liveAlerts: StateFlow<Boolean> = _liveAlerts

    fun setLiveAlerts(on: Boolean) {
        prefs.ownerLiveAlerts = on
        _liveAlerts.value = on
        OwnerAlertService.sync(AppGraph.appContext)
    }

    /** Ask a worker's phone (null = every paired phone) for a fresh location right now. Silent on the worker's side. */
    fun requestLive(workerId: String?, quiet: Boolean = false) =
        launchAction(if (quiet) null else "Live location requested. It usually arrives within a minute.") { repo.requestLiveLocation(workerId) }

    fun followLive(workerId: String) = launchAction("Following live for 15 minutes. The phone reports about every 30 seconds.") { repo.followLive(workerId, 15) }

    suspend fun loadTrail(workerId: String, sinceMs: Long): List<OwnerRepository.TrailPoint> =
        runCatching { repo.trail(workerId, sinceMs) }.getOrDefault(emptyList())

    private val _schedule = MutableStateFlow(prefs.schedule)
    /** The tracking hours currently saved (all workers). */
    val schedule: StateFlow<com.onsite.app.schedule.TrackingSchedule> = _schedule
    init { viewModelScope.launch { _schedule.value = repo.loadSchedule() } }

    /** Saves the hours; [done] gets null on success or a plain-language problem. */
    fun saveSchedule(s: com.onsite.app.schedule.TrackingSchedule, done: (String?) -> Unit = {}) {
        s.validationError()?.let { done(it); return }
        viewModelScope.launch {
            try {
                repo.saveSchedule(s)
                _schedule.value = s
                _messages.emit("Tracking hours saved. Phones update within a few minutes.")
                done(null)
            } catch (e: Exception) {
                done("Couldn't save. Check the internet and try again.")
            }
        }
    }

    /** The owner's per-worker tracking switch for one or more workers (applies on their phones within seconds). */
    fun setWorkerTracking(workerIds: List<String>, setting: WorkerTracking) {
        if (workerIds.isEmpty()) return
        val who = if (workerIds.size == 1) workers.value?.firstOrNull { it.id == workerIds[0] }?.name ?: "Worker"
                  else "${workerIds.size} workers"
        launchAction(
            when (setting) {
                WorkerTracking.OFF -> "$who: tracking off. No location or border alerts until you switch it back on."
                WorkerTracking.ON -> "$who: tracking all the time."
                WorkerTracking.AUTO -> "$who: tracking during your tracking hours."
            }
        ) { repo.setWorkerTracking(workerIds, setting) }
    }

    fun deleteAlert(id: String) = launchAction { repo.deleteAlerts(listOf(id)) }
    fun clearAlerts() = launchAction("All alerts removed") { repo.clearAlerts() }
    fun markRead(id: String) = launchAction { repo.markAlertRead(id) }

    companion object {
        const val AUTO_REFRESH_MS = 30_000L
        const val BAD_NUMBER = "Enter a valid mobile number, for example +91 90000 00000."
    }
}
