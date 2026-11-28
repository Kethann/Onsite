package com.onsite.app.geo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(val lat: Double, val lng: Double)

sealed interface SiteGeometry {
    data class Circle(val center: GeoPoint, val radiusM: Double) : SiteGeometry
    data class Polygon(val vertices: List<GeoPoint>) : SiteGeometry
}

/**
 * Pure geofence maths, no Android dependencies, so it runs in plain JVM unit tests.
 *
 * Status semantics, with `buffer` the GPS-tolerance band around the boundary:
 *  - INSIDE         inside the geometry and more than `buffer` metres from its edge
 *  - NEAR_BOUNDARY  within `buffer` metres of the edge, on either side
 *  - OUTSIDE        outside the geometry by more than `buffer` metres
 *
 * For a circle that means: OUTSIDE  ⇔  haversine(center, p) > radius + buffer.
 */
object GeofenceMath {

    /** Mean Earth radius (IUGG), metres. */
    const val EARTH_RADIUS_M = 6_371_008.8

    enum class Status { INSIDE, NEAR_BOUNDARY, OUTSIDE }

    data class Evaluation(
        val status: Status,
        /** True when the point is geometrically inside (ignores the buffer). */
        val isInside: Boolean,
        /** Unsigned distance from the point to the nearest boundary, metres. */
        val distanceToBoundaryM: Double,
    ) {
        /** Negative inside, positive outside — handy for sorting and display. */
        val signedDistanceM: Double get() = if (isInside) -distanceToBoundaryM else distanceToBoundaryM
    }

    private fun Double.rad() = this * PI / 180.0

    /** Great-circle distance in metres between two WGS84 points. */
    fun haversineMeters(a: GeoPoint, b: GeoPoint): Double {
        val dLat = (b.lat - a.lat).rad()
        val dLng = (b.lng - a.lng).rad()
        val h = sin(dLat / 2).let { it * it } +
            cos(a.lat.rad()) * cos(b.lat.rad()) * sin(dLng / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
    }

    fun evaluate(point: GeoPoint, geometry: SiteGeometry, bufferM: Double): Evaluation {
        require(bufferM >= 0) { "buffer must be >= 0" }
        val (inside, dist) = when (geometry) {
            is SiteGeometry.Circle -> {
                require(geometry.radiusM > 0) { "radius must be > 0" }
                val d = haversineMeters(geometry.center, point)
                (d <= geometry.radiusM) to abs(d - geometry.radiusM)
            }
            is SiteGeometry.Polygon -> {
                require(geometry.vertices.size >= 3) { "polygon needs at least 3 vertices" }
                isPointInPolygon(point, geometry.vertices) to distanceToPolygonEdgeMeters(point, geometry.vertices)
            }
        }
        val status = when {
            dist <= bufferM -> Status.NEAR_BOUNDARY
            inside -> Status.INSIDE
            else -> Status.OUTSIDE
        }
        return Evaluation(status, inside, dist)
    }

    /**
     * Layer index for nested zones: 1 if inside [inner] (the site boundary), then
     * 2, 3, … for the first outer polygon in [outer] that contains the point
     * (polygons with < 3 points are skipped), or outer.size + 2 if beyond all of them.
     * Inner layers win, so a sloppily drawn outer layer never hides an inner one.
     */
    fun layerOf(point: GeoPoint, inner: SiteGeometry, outer: List<List<GeoPoint>>): Int {
        val insideInner = when (inner) {
            is SiteGeometry.Circle -> haversineMeters(inner.center, point) <= inner.radiusM
            is SiteGeometry.Polygon -> inner.vertices.size >= 3 && isPointInPolygon(point, inner.vertices)
        }
        if (insideInner) return 1
        outer.forEachIndexed { i, ring -> if (ring.size >= 3 && isPointInPolygon(point, ring)) return i + 2 }
        return outer.size + 2
    }

    /**
     * Ramer–Douglas–Peucker simplification of a traced path in planar (screen)
     * coordinates, used to turn a finger-drawn stroke into a clean polygon.
     */
    fun simplifyPath(points: List<Pair<Double, Double>>, tolerance: Double): List<Pair<Double, Double>> {
        if (points.size < 3) return points
        val keep = BooleanArray(points.size).also { it[0] = true; it[points.lastIndex] = true }
        val stack = ArrayDeque<Pair<Int, Int>>().apply { add(0 to points.lastIndex) }
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var maxD = -1.0
            var idx = -1
            for (i in a + 1 until b) {
                val (px, py) = points[i]
                val d = pointToSegment(px, py, points[a].first, points[a].second, points[b].first, points[b].second)
                if (d > maxD) { maxD = d; idx = i }
            }
            if (idx != -1 && maxD > tolerance) {
                keep[idx] = true
                stack.add(a to idx); stack.add(idx to b)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    /**
     * Ray casting (even–odd rule): cast a ray from the point towards +longitude
     * and count edge crossings. Treats lat/lng as planar, which is accurate at
     * construction-site scale (hundreds of metres). Points exactly on an edge
     * count as inside.
     */
    fun isPointInPolygon(p: GeoPoint, polygon: List<GeoPoint>): Boolean {
        val n = polygon.size
        if (n < 3) return false
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val a = polygon[i]
            val b = polygon[j]
            if (isOnSegment(p, a, b)) return true
            val crosses = (a.lat > p.lat) != (b.lat > p.lat) &&
                p.lng < (b.lng - a.lng) * (p.lat - a.lat) / (b.lat - a.lat) + a.lng
            if (crosses) inside = !inside
            j = i
        }
        return inside
    }

    private fun isOnSegment(p: GeoPoint, a: GeoPoint, b: GeoPoint, eps: Double = 1e-12): Boolean {
        val cross = (b.lng - a.lng) * (p.lat - a.lat) - (b.lat - a.lat) * (p.lng - a.lng)
        if (abs(cross) > eps) return false
        return p.lng >= min(a.lng, b.lng) - eps && p.lng <= max(a.lng, b.lng) + eps &&
            p.lat >= min(a.lat, b.lat) - eps && p.lat <= max(a.lat, b.lat) + eps
    }

    /**
     * Minimum distance (metres) from the point to any polygon edge. Each vertex
     * is projected onto a local equirectangular plane centred on the point,
     * then a standard point-to-segment distance is taken.
     */
    fun distanceToPolygonEdgeMeters(p: GeoPoint, polygon: List<GeoPoint>): Double {
        val cosLat = cos(p.lat.rad())
        fun project(g: GeoPoint): Pair<Double, Double> =
            ((g.lng - p.lng).rad() * cosLat * EARTH_RADIUS_M) to ((g.lat - p.lat).rad() * EARTH_RADIUS_M)

        var best = Double.MAX_VALUE
        for (i in polygon.indices) {
            val (ax, ay) = project(polygon[i])
            val (bx, by) = project(polygon[(i + 1) % polygon.size])
            best = min(best, pointToSegment(0.0, 0.0, ax, ay, bx, by))
        }
        return best
    }

    private fun pointToSegment(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        val cx = ax + t * dx
        val cy = ay + t * dy
        return sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy))
    }

    /** Initial great-circle bearing from [from] to [to], degrees clockwise from north (0–360). */
    fun bearingDeg(from: GeoPoint, to: GeoPoint): Double {
        val φ1 = from.lat.rad()
        val φ2 = to.lat.rad()
        val Δλ = (to.lng - from.lng).rad()
        val y = sin(Δλ) * cos(φ2)
        val x = cos(φ1) * sin(φ2) - sin(φ1) * cos(φ2) * cos(Δλ)
        return (kotlin.math.atan2(y, x) * 180.0 / PI + 360.0) % 360.0
    }

    /** 8-point compass label for a bearing: N, NE, E, … */
    fun compass(bearingDeg: Double): String =
        listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(((bearingDeg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8]

    /** Vertex average — good enough to centre a map camera on a site polygon. */
    fun centroid(points: List<GeoPoint>): GeoPoint {
        require(points.isNotEmpty())
        return GeoPoint(points.sumOf { it.lat } / points.size, points.sumOf { it.lng } / points.size)
    }

    /** Point `distanceM` metres from `origin` along `bearingDeg` (for drawing circles). */
    fun destination(origin: GeoPoint, bearingDeg: Double, distanceM: Double): GeoPoint {
        val δ = distanceM / EARTH_RADIUS_M
        val θ = bearingDeg.rad()
        val φ1 = origin.lat.rad()
        val λ1 = origin.lng.rad()
        val φ2 = asin(sin(φ1) * cos(δ) + cos(φ1) * sin(δ) * cos(θ))
        val λ2 = λ1 + kotlin.math.atan2(sin(θ) * sin(δ) * cos(φ1), cos(δ) - sin(φ1) * sin(φ2))
        return GeoPoint(φ2 * 180.0 / PI, ((λ2 * 180.0 / PI + 540.0) % 360.0) - 180.0)
    }

    /** Polygon approximating a circle, for map overlays. */
    fun circleToPolygon(center: GeoPoint, radiusM: Double, segments: Int = 64): List<GeoPoint> =
        (0 until segments).map { destination(center, 360.0 * it / segments, radiusM) }
}
