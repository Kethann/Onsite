package com.onsite.app

import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertType
import com.onsite.app.data.remote.MassMovementDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MassMovementDetectorTest {
    private var n = 0
    private fun a(worker: String, type: AlertType, t: Long) = AlertEventEntity(
        id = "id${n++}", ownerId = "o", workerId = worker, workerName = worker, siteId = null,
        type = type, severity = type.severity, message = "", createdAt = t,
    )

    @Test fun oneWorkerCrossingIsOnlyANotification() {
        val d = MassMovementDetector()
        assertNull(d.onAlerts(listOf(a("a", AlertType.LAYER_2, 0)), 0))
    }

    @Test fun twoWorkersCrossingTogetherIsRed() {
        val d = MassMovementDetector()
        assertNull(d.onAlerts(listOf(a("a", AlertType.LAYER_2, 0)), 0))
        val r = d.onAlerts(listOf(a("b", AlertType.LAYER_2, 60_000)), 60_000)
        assertNotNull(r); assertEquals(2, r!!.workerIds.size)
    }

    @Test fun sameWorkerTwiceDoesNotCount() {
        val d = MassMovementDetector()
        d.onAlerts(listOf(a("a", AlertType.LAYER_2, 0)), 0)
        assertNull(d.onAlerts(listOf(a("a", AlertType.LAYER_3, 30_000)), 30_000))
    }

    @Test fun crossingsFarApartDoNotCount() {
        val d = MassMovementDetector()
        d.onAlerts(listOf(a("a", AlertType.LAYER_2, 0)), 0)
        assertNull(d.onAlerts(listOf(a("b", AlertType.LAYER_2, 20 * 60_000)), 20 * 60_000))
    }

    @Test fun returningOrBatteryAlertsAreIgnored() {
        val d = MassMovementDetector()
        d.onAlerts(listOf(a("a", AlertType.ZONE_ENTER, 0), a("b", AlertType.BATTERY_LOW, 0)), 0)
        assertNull(d.onAlerts(listOf(a("c", AlertType.ZONE_ENTER, 1)), 1))
    }

    @Test fun cooldownStopsRepeats() {
        val d = MassMovementDetector()
        d.onAlerts(listOf(a("a", AlertType.LAYER_2, 0)), 0)
        assertNotNull(d.onAlerts(listOf(a("b", AlertType.LAYER_2, 1000)), 1000))
        assertNull(d.onAlerts(listOf(a("c", AlertType.LAYER_2, 2000)), 2000))
    }
}
