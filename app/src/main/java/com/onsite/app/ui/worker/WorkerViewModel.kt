package com.onsite.app.ui.worker

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onsite.app.core.AppGraph
import com.onsite.app.core.SecurePrefs
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.remote.WorkerRepository
import com.onsite.app.geo.GeoPoint
import com.onsite.app.sync.SyncScheduler
import com.onsite.app.tracking.LocationProvider
import com.onsite.app.tracking.TrackingService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface PairState {
    data object Idle : PairState
    data object Working : PairState
    data class Success(val pairing: WorkerRepository.Pairing) : PairState
    data class Error(val message: String) : PairState
}

@OptIn(ExperimentalCoroutinesApi::class)
class WorkerViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = AppGraph.prefs
    private val repo = AppGraph.workerRepository

    private val _pair = MutableStateFlow<PairState>(PairState.Idle)
    val pairState: StateFlow<PairState> = _pair

    val site: StateFlow<SiteEntity?> = prefs.changes
        .map { prefs.siteId }
        .flatMapLatest { id -> if (id == null) flowOf(null) else AppGraph.db.siteDao().observe(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val pendingUploads: StateFlow<Int> = AppGraph.db.outboxDao().observePendingLocationCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun pair(code: String) {
        if (_pair.value is PairState.Working) return
        _pair.value = PairState.Working
        viewModelScope.launch {
            _pair.value = try {
                PairState.Success(repo.pair(code))
            } catch (e: Exception) {
                PairState.Error(e.message ?: "Pairing failed. Please try again.")
            }
        }
    }

    fun debugLocalPair() {
        _pair.value = PairState.Working
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val fix = runCatching { LocationProvider(ctx).currentFix(15_000) }.getOrNull()
            repo.debugLocalPair(fix?.let { GeoPoint(it.lat, it.lng) } ?: GeoPoint(17.4435, 78.3772))
            _pair.value = PairState.Success(WorkerRepository.Pairing("Demo Worker", "Demo Site"))
        }
    }

    fun resetPairError() { if (_pair.value is PairState.Error) _pair.value = PairState.Idle }

    fun completeSetup() {
        val ctx = getApplication<Application>()
        prefs.setupComplete = true
        viewModelScope.launch { com.onsite.app.tracking.AlertManager.raise(ctx, com.onsite.app.data.local.AlertType.SETUP_DONE) }
        SyncScheduler.schedulePeriodic(ctx)
        TrackingService.start(ctx, TrackingService.ACTION_SAMPLE_NOW)
    }

    val pinSaving = MutableStateFlow(false)
    val pinError = MutableStateFlow<String?>(null)

    /** Sends the PIN to the owner first (needs internet), then stores it on this phone. */
    fun savePin(pin: String) {
        if (pinSaving.value) return
        pinSaving.value = true; pinError.value = null
        viewModelScope.launch {
            try {
                repo.uploadPin(pin)
                prefs.setPin(pin)
            } catch (e: Exception) {
                pinError.value = "Couldn't send the PIN to your owner. Check your internet connection and try again."
            } finally { pinSaving.value = false }
        }
    }

    fun checkPin(pin: String): SecurePrefs.PinResult = prefs.checkPin(pin)

    /** PIN-verified full reset: stop tracking, drop admin, wipe local data. */
    fun unpairAndReset(onDone: () -> Unit) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            com.onsite.app.data.remote.WorkerReset.perform(ctx)
            onDone()
        }
    }
}
