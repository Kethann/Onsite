package com.onsite.app

import com.onsite.app.geo.GeoPoint
import com.onsite.app.geo.GeofenceMath
import com.onsite.app.geo.GeofenceMath.Status
import com.onsite.app.geo.SiteGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeofenceMathTest {

    // ---- Haversine with known reference distances ----

    @Test fun oneDegreeOfLatitudeIsAbout111km() {
        val d = GeofenceMath.haversineMeters(GeoPoint(0.0, 0.0), GeoPoint(1.0, 0.0))
        assertEquals(111_195.0, d, 5.0) // 2πR/360
    }

    @Test fun samePointIsZero() {
        val p = GeoPoint(17.385, 78.4867)
        assertEquals(0.0, GeofenceMath.haversineMeters(p, p), 1e-9)
    }

    @Test fun londonToParis() {
        // Big Ben → Eiffel Tower, reference great-circle distance ≈ 340.6 km
        val d = GeofenceMath.haversineMeters(GeoPoint(51.5007, -0.1246), GeoPoint(48.8584, 2.2945))
        assertEquals(340_600.0, d, 1_500.0)
    }

    @Test fun jfkToLax() {
        // Reference ≈ 3,983 km (R = 6371 km)
        val d = GeofenceMath.haversineMeters(GeoPoint(40.6413, -73.7781), GeoPoint(33.9416, -118.4085))
        assertEquals(3_983_000.0, d, 10_000.0)
    }

    @Test fun haversineIsSymmetric() {
        val a = GeoPoint(12.9716, 77.5946)
        val b = GeoPoint(13.0827, 80.2707)
        assertEquals(GeofenceMath.haversineMeters(a, b), GeofenceMath.haversineMeters(b, a), 1e-6)
    }

    // ---- Circle sites ----

    private val hyd = GeoPoint(17.3850, 78.4867)
    private val circle = SiteGeometry.Circle(hyd, radiusM = 200.0)

    /** A point `m` metres due north of the circle centre. */
    private fun north(m: Double) = GeofenceMath.destination(hyd, 0.0, m)

    @Test fun circleCentreIsInside() {
        val e = GeofenceMath.evaluate(hyd, circle, bufferM = 25.0)
        assertEquals(Status.INSIDE, e.status)
        assertTrue(e.isInside)
        assertEquals(200.0, e.distanceToBoundaryM, 0.5)
    }

    @Test fun circleJustInsideEdgeIsNearBoundary() {
        val e = GeofenceMath.evaluate(north(190.0), circle, 25.0)
        assertEquals(Status.NEAR_BOUNDARY, e.status)
        assertTrue(e.isInside)
        assertEquals(10.0, e.distanceToBoundaryM, 0.5)
    }

    @Test fun circleInsideBufferOutsideIsNearBoundary() {
        val e = GeofenceMath.evaluate(north(220.0), circle, 25.0)
        assertEquals(Status.NEAR_BOUNDARY, e.status)
        assertFalse(e.isInside)
        assertEquals(20.0, e.distanceToBoundaryM, 0.5)
    }

    @Test fun circleBeyondRadiusPlusBufferIsOutside() {
        val e = GeofenceMath.evaluate(north(300.0), circle, 25.0)
        assertEquals(Status.OUTSIDE, e.status)
        assertEquals(100.0, e.distanceToBoundaryM, 0.5)
        assertEquals(100.0, e.signedDistanceM, 0.5)
    }

    @Test fun zeroBufferHasNoNearBand() {
        assertEquals(Status.INSIDE, GeofenceMath.evaluate(north(199.0), circle, 0.0).status)
        assertEquals(Status.OUTSIDE, GeofenceMath.evaluate(north(201.0), circle, 0.0).status)
    }

    // ---- Polygon sites ----

    // ~1.1 km square around (0.005, 0.005)
    private val square = listOf(
        GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.01), GeoPoint(0.01, 0.01), GeoPoint(0.01, 0.0),
    )

    // U-shaped (concave) polygon: notch cut from the top middle
    private val uShape = listOf(
        GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.03), GeoPoint(0.03, 0.03), GeoPoint(0.03, 0.02),
        GeoPoint(0.01, 0.02), GeoPoint(0.01, 0.01), GeoPoint(0.03, 0.01), GeoPoint(0.03, 0.0),
    )

    @Test fun rayCastingSquare() {
        assertTrue(GeofenceMath.isPointInPolygon(GeoPoint(0.005, 0.005), square))
        assertFalse(GeofenceMath.isPointInPolygon(GeoPoint(0.015, 0.005), square))
        assertFalse(GeofenceMath.isPointInPolygon(GeoPoint(-0.001, -0.001), square))
    }

    @Test fun rayCastingConcave() {
        assertTrue(GeofenceMath.isPointInPolygon(GeoPoint(0.02, 0.005), uShape))   // left arm
        assertTrue(GeofenceMath.isPointInPolygon(GeoPoint(0.02, 0.025), uShape))   // right arm
        assertFalse(GeofenceMath.isPointInPolygon(GeoPoint(0.02, 0.015), uShape))  // in the notch
        assertTrue(GeofenceMath.isPointInPolygon(GeoPoint(0.005, 0.015), uShape))  // base
    }

    @Test fun pointOnEdgeAndVertexCountsAsInside() {
        assertTrue(GeofenceMath.isPointInPolygon(GeoPoint(0.0, 0.005), square))
        assertTrue(GeofenceMath.isPointInPolygon(GeoPoint(0.01, 0.01), square))
    }

    @Test fun windingOrderDoesNotMatter() {
        val p = GeoPoint(0.005, 0.005)
        assertTrue(GeofenceMath.isPointInPolygon(p, square.reversed()))
    }

    @Test fun polygonDistanceToEdge() {
        // centre of square: 0.005° to every edge ≈ 556 m
        val e = GeofenceMath.evaluate(GeoPoint(0.005, 0.005), SiteGeometry.Polygon(square), 30.0)
        assertEquals(Status.INSIDE, e.status)
        assertEquals(556.0, e.distanceToBoundaryM, 2.0)
    }

    @Test fun polygonOutsideStatusAndDistance() {
        // 0.002° east of the east edge ≈ 222 m
        val e = GeofenceMath.evaluate(GeoPoint(0.005, 0.012), SiteGeometry.Polygon(square), 30.0)
        assertEquals(Status.OUTSIDE, e.status)
        assertEquals(222.4, e.distanceToBoundaryM, 2.0)
    }

    @Test fun polygonNearBoundaryOutside() {
        // ~11 m east of the east edge, buffer 30 m
        val e = GeofenceMath.evaluate(GeoPoint(0.005, 0.0101), SiteGeometry.Polygon(square), 30.0)
        assertEquals(Status.NEAR_BOUNDARY, e.status)
        assertFalse(e.isInside)
    }

    @Test fun polygonNearestCornerDistance() {
        // diagonal from (0,0): 0.001° south and west ≈ 157 m
        val d = GeofenceMath.distanceToPolygonEdgeMeters(GeoPoint(-0.001, -0.001), square)
        assertEquals(157.2, d, 1.5)
    }

    @Test fun realSitePolygonHyderabad() {
        // A small block-sized site; a worker in the middle and one across the road
        val site = listOf(
            GeoPoint(17.4401, 78.3489), GeoPoint(17.4401, 78.3509),
            GeoPoint(17.4386, 78.3509), GeoPoint(17.4386, 78.3489),
        )
        val g = SiteGeometry.Polygon(site)
        assertEquals(Status.INSIDE, GeofenceMath.evaluate(GeoPoint(17.43935, 78.3499), g, 20.0).status)
        assertEquals(Status.OUTSIDE, GeofenceMath.evaluate(GeoPoint(17.4420, 78.3499), g, 20.0).status)
    }

    // ---- Helpers ----

    @Test fun destinationRoundTrip() {
        val p = GeofenceMath.destination(hyd, 73.0, 1_234.0)
        assertEquals(1_234.0, GeofenceMath.haversineMeters(hyd, p), 0.5)
    }

    @Test fun circlePolygonVerticesLieOnRadius() {
        GeofenceMath.circleToPolygon(hyd, 150.0, 32).forEach {
            assertEquals(150.0, GeofenceMath.haversineMeters(hyd, it), 0.5)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun degeneratePolygonRejected() {
        GeofenceMath.evaluate(hyd, SiteGeometry.Polygon(listOf(hyd, hyd)), 10.0)
    }
}
