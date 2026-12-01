package com.onsite.app

import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.data.local.WorkerEntity
import com.onsite.app.geo.GeofenceMath
import com.onsite.app.geo.GeoPoint
import com.onsite.app.ui.owner.Dot
import com.onsite.app.ui.owner.WorkerStatusCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkerStatusTest {
    private val center = GeoPoint(17.385, 78.4867)
    private val site = SiteEntity(
        id = "s", ownerId = "o", name = "Site", type = SiteType.CIRCLE,
        centerLat = center.lat, centerLng = center.lng, radiusM = 200.0, bufferM = 20.0,
        polygon = emptyList(), shiftStartMin = 0, shiftEndMin = 0, updatedAt = 0,
    )
    private val now = 1_700_000_000_000L

    private fun worker(distNorth: Double?, ageMin: Long = 2, gps: Boolean = true, battery: Int = 80) = WorkerEntity(
        id = "w$distNorth$ageMin", ownerId = "o", name = "W", siteId = "s", deviceUid = "d",
        lastLat = distNorth?.let { GeofenceMath.destination(center, 0.0, it).lat },
        lastLng = distNorth?.let { GeofenceMath.destination(center, 0.0, it).lng },
        lastUpdate = now - ageMin * 60_000, gpsEnabled = gps, lastBattery = battery, intervalMin = 10,
    )

    private fun dot(w: WorkerEntity) = WorkerStatusCalculator.compute(w, site, now, 30).dot

    @Test fun insideIsGreen() = assertEquals(Dot.GREEN, dot(worker(50.0)))
    @Test fun nearIsAmber() = assertEquals(Dot.AMBER, dot(worker(210.0)))
    @Test fun outsideIsRed() = assertEquals(Dot.RED, dot(worker(500.0)))
    @Test fun staleIsRed() = assertEquals(Dot.RED, dot(worker(50.0, ageMin = 45)))
    @Test fun gpsOffIsRed() = assertEquals(Dot.RED, dot(worker(50.0, gps = false)))
    @Test fun lowBatteryIsAmber() = assertEquals(Dot.AMBER, dot(worker(50.0, battery = 9)))
    @Test fun unpairedIsGrey() = assertEquals(Dot.GREY, dot(worker(50.0).copy(deviceUid = null)))

    @Test fun sortPutsAttentionFirst() {
        val list = listOf(worker(50.0), worker(500.0), worker(210.0)).map {
            WorkerStatusCalculator.compute(it, site, now, 30)
        }
        assertEquals(listOf(Dot.RED, Dot.AMBER, Dot.GREEN), WorkerStatusCalculator.sortForAttention(list).map { it.dot })
    }

    @Test fun switchedOffIsGreyAndNeverOffline() {
        val s = WorkerStatusCalculator.compute(worker(500.0, ageMin = 300), site, now, 30, switchedOff = true)
        assertEquals(Dot.GREY, s.dot)
        assertFalse(s.offline) // no "offline" alert for a phone the owner switched off
        assertFalse(s.beyondRed)
    }

    @Test fun offDutyIsGreyAndNeverOffline() {
        val s = WorkerStatusCalculator.compute(worker(50.0, ageMin = 300), site, now, 30, offDuty = true)
        assertEquals(Dot.GREY, s.dot)
        assertFalse(s.offline)
    }

    @Test fun justSwitchedBackOnIsNotOfflineYet() {
        val w = worker(50.0, ageMin = 300).copy(trackingChangedAt = now - 2 * 60_000)
        val s = WorkerStatusCalculator.compute(w, site, now, 30)
        assertFalse(s.offline)
        assertTrue(WorkerStatusCalculator.compute(w.copy(trackingChangedAt = now - 60 * 60_000), site, now, 30).offline)
    }
}
