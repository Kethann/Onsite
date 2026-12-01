package com.onsite.app.ui.owner

import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.WorkerEntity
import com.onsite.app.geo.GeofenceMath

enum class Dot { GREEN, AMBER, RED, GREY }

data class WorkerStatus(
    val worker: WorkerEntity,
    val site: SiteEntity?,
    val dot: Dot,
    val reason: String,
    /** Signed: negative = inside site, positive = outside; null if unknown. */
    val signedDistanceM: Double?,
    val offline: Boolean,
    /** 1 = L1 (site), 2 = L2, 3 = L3, 4 = beyond; null if the site has no layers or no fix. */
    val layer: Int? = null,
    /** Past the outermost line: the phone switches to live tracking (a fix about every 30 s). */
    val beyondRed: Boolean = false,
) {
    val needsAttention: Boolean get() = dot == Dot.RED || dot == Dot.AMBER
}

/** Pure, unit-tested mapping from a worker's last report to a dashboard status. */
object WorkerStatusCalculator {

    const val LOW_BATTERY = 15

    /**
     * [offDuty]: outside the tracking hours for this worker (phones are quiet on purpose).
     * [switchedOff]: the owner switched this worker's tracking off.
     * In both cases a quiet phone is not "offline", so [WorkerStatus.offline] stays false and no alert is raised.
     */
    fun compute(
        worker: WorkerEntity, site: SiteEntity?, now: Long, offlineThresholdMin: Int,
        offDuty: Boolean = false, switchedOff: Boolean = false,
    ): WorkerStatus {
        val eval = if (site != null && worker.lastLat != null && worker.lastLng != null)
            runCatching { site.evaluate(worker.lastLat, worker.lastLng) }.getOrNull() else null
        val signed = eval?.signedDistanceM
        val ageMin = worker.lastUpdate?.let { (now - it) / 60_000 }
        // Silence counts from the last report, or from when the owner last switched tracking (a phone just
        // switched back on gets the normal time to report).
        val silentMin = worker.lastUpdate?.let { (now - maxOf(it, worker.trackingChangedAt ?: 0L)) / 60_000 }
        // Offline threshold scales with the device's own reporting interval (low battery = slower).
        val threshold = maxOf(offlineThresholdMin, (worker.intervalMin ?: 10) * 3)
        val silent = silentMin != null && silentMin > threshold
        val offline = silent && !offDuty && !switchedOff

        val layer = if (site != null && worker.lastLat != null && worker.lastLng != null)
            site.layerOf(worker.lastLat, worker.lastLng) else null

        val beyondRed = !silent && !switchedOff && worker.gpsEnabled != false &&
            eval?.status == GeofenceMath.Status.OUTSIDE && (layer == null || layer >= 4)
        fun s(dot: Dot, reason: String) = WorkerStatus(worker, site, dot, reason, signed, offline, layer, beyondRed)

        return when {
            worker.deviceUid == null -> s(Dot.GREY, "Not paired yet")
            switchedOff -> s(Dot.GREY, "Tracking off (switched off by you)")
            site == null -> s(Dot.GREY, "No site assigned")
            worker.lastUpdate == null -> s(Dot.GREY, "Waiting for first update")
            silent && offDuty -> s(Dot.GREY, "Off duty (outside tracking hours)")
            offline -> s(Dot.RED, "Offline for ${formatAge(ageMin!!)}")
            worker.gpsEnabled == false -> s(Dot.RED, "Location turned off")
            eval?.status == GeofenceMath.Status.OUTSIDE && layer == 2 -> s(Dot.AMBER, "Amber zone (L2)")
            eval?.status == GeofenceMath.Status.OUTSIDE && layer == 3 -> s(Dot.RED, "Red zone (L3)")
            eval?.status == GeofenceMath.Status.OUTSIDE && layer != null -> s(Dot.RED, "Beyond the red line: LIVE")
            eval?.status == GeofenceMath.Status.OUTSIDE -> s(Dot.RED, "Outside site: LIVE")
            eval?.status == GeofenceMath.Status.NEAR_BOUNDARY -> s(Dot.AMBER, "Near site boundary")
            (worker.lastBattery ?: 100) <= LOW_BATTERY && worker.lastCharging != true ->
                s(Dot.AMBER, "Battery low (${worker.lastBattery}%)")
            eval == null -> s(Dot.AMBER, "No location yet")
            else -> s(Dot.GREEN, "On site")
        }
    }

    private fun formatAge(min: Long) = if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"

    /** Attention first: red, amber, green, grey; within a group, stalest first. */
    fun sortForAttention(list: List<WorkerStatus>): List<WorkerStatus> =
        list.sortedWith(
            compareBy<WorkerStatus> {
                when (it.dot) { Dot.RED -> 0; Dot.AMBER -> 1; Dot.GREEN -> 2; Dot.GREY -> 3 }
            }.thenBy { it.worker.lastUpdate ?: Long.MAX_VALUE }
                .thenBy { it.worker.name.lowercase() }
        )
}
