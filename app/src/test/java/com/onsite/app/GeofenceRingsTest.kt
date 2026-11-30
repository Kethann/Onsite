package com.onsite.app

import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.geo.GeoPoint
import com.onsite.app.geo.GeofenceMath
import com.onsite.app.tracking.GeofenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeofenceRingsTest {
    private val c = GeoPoint(17.4435, 78.3772)
    private fun circle(r: Double) = SiteEntity(
        id = "s", ownerId = "o", name = "S", type = SiteType.CIRCLE, centerLat = c.lat, centerLng = c.lng,
        radiusM = r, bufferM = 0.0, polygon = emptyList(), shiftStartMin = 0, shiftEndMin = 0, updatedAt = 0,
    )

    @Test fun circleSiteGetsApproachEdgeOuterRings() {
        val rings = GeofenceManager.ringsFor(circle(300.0), nearM = 100.0).associateBy { it.id }
        assertEquals(200.0, rings.getValue("approach").radiusM, 0.001) // a little inside the border
        assertEquals(300.0, rings.getValue("edge").radiusM, 0.001)     // the border itself
        assertEquals(400.0, rings.getValue("outer").radiusM, 0.001)    // a little outside it
    }

    @Test fun smallCircleKeepsApproachRingUsable() {
        val approach = GeofenceManager.ringsFor(circle(120.0), nearM = 100.0).first { it.id == "approach" }
        assertTrue("approach ring must stay at least 100 m", approach.radiusM >= 100.0)
        assertTrue("and inside the border", approach.radiusM < 120.0 || approach.radiusM == 100.0)
    }

    @Test fun drawnShapeRingsSurroundAndFitInside() {
        // ~400 m wide square: the edge ring must contain every corner, the approach ring must fit inside the square.
        val sq = listOf(
            GeofenceMath.destination(GeofenceMath.destination(c, 0.0, 200.0), 270.0, 200.0),
            GeofenceMath.destination(GeofenceMath.destination(c, 0.0, 200.0), 90.0, 200.0),
            GeofenceMath.destination(GeofenceMath.destination(c, 180.0, 200.0), 90.0, 200.0),
            GeofenceMath.destination(GeofenceMath.destination(c, 180.0, 200.0), 270.0, 200.0),
        )
        val site = circle(0.0).copy(type = SiteType.POLYGON, polygon = sq)
        val rings = GeofenceManager.ringsFor(site, nearM = 100.0).associateBy { it.id }
        val centre = rings.getValue("edge").centre
        assertTrue(sq.all { GeofenceMath.haversineMeters(centre, it) <= rings.getValue("edge").radiusM + 0.5 })
        assertTrue(rings.getValue("approach").radiusM <= 200.0 + 0.5) // never reaches beyond the nearest edge
        assertTrue(rings.getValue("outer").radiusM > rings.getValue("edge").radiusM)
    }

    @Test fun shapeWithFewPointsGetsNoRings() {
        val site = circle(0.0).copy(type = SiteType.POLYGON, polygon = listOf(c, c))
        assertTrue(GeofenceManager.ringsFor(site).isEmpty())
    }
}
