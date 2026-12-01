package com.onsite.app.tracking

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One reminder per location-off episode; repeated checks must not restart the grace period. */
internal class LocationReminder(
    private val scope: CoroutineScope,
    private val stillNeeded: () -> Boolean,
    private val show: () -> Unit,
    private val clear: () -> Unit,
) {
    private var pending: Job? = null

    fun update(locationEnabled: Boolean) {
        if (locationEnabled) {
            stop()
        } else if (pending == null) {
            pending = scope.launch {
                delay(DELAY_MS)
                if (stillNeeded()) show()
            }
        }
    }

    fun stop() {
        pending?.cancel()
        pending = null
        clear()
    }

    companion object {
        const val DELAY_MS = 60_000L
    }
}
