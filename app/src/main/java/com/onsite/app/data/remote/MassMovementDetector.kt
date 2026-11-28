package com.onsite.app.data.remote

import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertType

/**
 * Owner-side "group crossing" detector. One worker crossing out of L1 (into L2/L3,
 * beyond, or off a layer-less site) is only a notification. When [minWorkers] or more
 * DIFFERENT workers cross outwards within [windowMs] of each other, the owner gets a
 * single red alert instead. A [cooldownMs] stops repeats.
 *
 * There is no backend, so this runs on the owner's device over incoming alerts
 * (in-app listener, background watch and poll worker all feed it).
 */
class MassMovementDetector(
    private val minWorkers: Int = 2,
    private val windowMs: Long = 10 * 60_000L,
    private val cooldownMs: Long = 30 * 60_000L,
) {
    data class Result(val workerIds: List<String>, val names: List<String>)

    private val seen = LinkedHashSet<String>()
    private val crossings = LinkedHashMap<String, Pair<String?, Long>>() // workerId -> (name, time)
    private var lastFiredAt: Long? = null

    @Synchronized
    fun onAlerts(alerts: List<AlertEventEntity>, now: Long): Result? {
        for (a in alerts.sortedBy { it.createdAt }) {
            if (a.type !in OUTWARD) continue
            val w = a.workerId ?: continue
            if (!seen.add(a.id)) continue
            if (seen.size > 500) seen.remove(seen.first())
            crossings[w] = a.workerName to now // owner clock: worker clocks may be skewed
        }
        crossings.entries.removeAll { now - it.value.second > windowMs }
        if (crossings.size < minWorkers) return null
        if (lastFiredAt?.let { now - it < cooldownMs } == true) return null
        lastFiredAt = now
        return Result(crossings.keys.toList(), crossings.values.mapNotNull { it.first })
    }

    companion object {
        private val OUTWARD = setOf(AlertType.LAYER_2, AlertType.LAYER_3, AlertType.BEYOND_LAYERS, AlertType.ZONE_EXIT)
    }
}
