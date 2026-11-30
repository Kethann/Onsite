package com.onsite.app

import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.data.local.WorkerEntity
import com.onsite.app.geo.GeoPoint
import com.onsite.app.geo.GeofenceMath
import com.onsite.app.ui.owner.Dot
import com.onsite.app.ui.owner.WorkerStatusCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerTest {
    private val c = GeoPoint(17.4435, 78.3772)
    private fun ring(r: Double) = GeofenceMath.circleToPolygon(c, r, 24)
    private val site = SiteEntity(
        id = "s", ownerId = "o", name = "S", type = SiteType.CIRCLE, centerLat = c.lat, centerLng = c.lng,
        radiusM = 200.0, bufferM = 20.0, polygon = emptyList(), shiftStartMin = 0, shiftEndMin = 0, updatedAt = 0,
        layer2 = ring(500.0), layer3 = ring(1000.0),
    )
    private fun north(m: Double) = GeofenceMath.destination(c, 0.0, m)
    private fun layer(m: Double, s: SiteEntity = site) = north(m).let { s.layerOf(it.lat, it.lng) }

    @Test fun layersByDistance() {
        assertEquals(1, layer(100.0))
        assertEquals(2, layer(350.0))
        assertEquals(3, layer(800.0))
        assertEquals(4, layer(1500.0))
    }

    @Test fun noLayersMeansNull() = assertNull(layer(800.0, site.copy(layer2 = emptyList(), layer3 = emptyList())))

    @Test fun onlyL3Set() {
        val s = site.copy(layer2 = emptyList())
        assertEquals(3, layer(350.0, s))
        assertEquals(4, layer(1500.0, s))
    }

    @Test fun innerLayerWinsEvenIfOuterDrawnBadly() {
        // L2 drawn off to the side, not covering the site: a point in the site is still L1.
        val s = site.copy(layer2 = GeofenceMath.circleToPolygon(north(150.0), 100.0, 12))
        assertEquals(1, layer(100.0, s))
    }

    private fun status(m: Double) = WorkerStatusCalculator.compute(
        WorkerEntity(
            id = "w", ownerId = "o", name = "W", siteId = "s", deviceUid = "d",
            lastLat = north(m).lat, lastLng = north(m).lng, lastUpdate = 1_000L, gpsEnabled = true,
            lastBattery = 80, intervalMin = 10,
        ),
        site, now = 1_000L + 60_000, offlineThresholdMin = 30,
    )

    @Test fun statusPerLayer() {
        assertEquals(Dot.GREEN, status(100.0).dot)
        assertEquals(Dot.AMBER to "Amber zone (L2)", status(350.0).let { it.dot to it.reason })
        assertEquals(Dot.RED to "Red zone (L3)", status(800.0).let { it.dot to it.reason })
        assertEquals(Dot.RED to "Beyond the red line: LIVE", status(1500.0).let { it.dot to it.reason })
        assertEquals(2, status(350.0).layer)
    }

    @Test fun simplifyKeepsCornersDropsNoise() {
        // A square traced with many points along each edge plus 0.5 px jitter.
        val pts = buildList {
            for (i in 0..50) add(i * 2.0 to if (i % 2 == 0) 0.0 else 0.5)
            for (i in 0..50) add(100.0 to i * 2.0)
            for (i in 50 downTo 0) add(i * 2.0 to 100.0)
        }
        val out = GeofenceMath.simplifyPath(pts, tolerance = 2.0)
        assertTrue("got ${out.size}", out.size <= 5)
        assertEquals(0.0 to 0.0, out.first())
        assertTrue(out.contains(100.0 to 0.0) || out.any { it.first == 100.0 && it.second < 3 })
    }
}

class BearingTest {
    private val c = GeoPoint(17.4435, 78.3772)
    @Test fun compassAndBearing() {
        listOf(0.0 to "N", 45.0 to "NE", 90.0 to "E", 180.0 to "S", 270.0 to "W", 350.0 to "N").forEach { (b, label) ->
            val p = GeofenceMath.destination(c, b, 800.0)
            assertEquals(b, GeofenceMath.bearingDeg(c, p).let { if (b == 0.0 && it > 359.9) 0.0 else it }, 0.1)
            assertEquals(label, GeofenceMath.compass(GeofenceMath.bearingDeg(c, p)))
            assertEquals(800.0, GeofenceMath.haversineMeters(c, p), 0.5)
        }
    }
}
