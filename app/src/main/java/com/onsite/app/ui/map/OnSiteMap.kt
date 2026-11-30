package com.onsite.app.ui.map

import android.annotation.SuppressLint
import android.graphics.PointF
import android.view.MotionEvent
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import kotlinx.coroutines.delay
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.onsite.app.geo.GeoPoint
import com.onsite.app.geo.GeofenceMath
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import java.util.Locale

/** A filled boundary. [layer] 1 = site boundary (solid), 2/3 = outer L2/L3 rings (dashed, faint). */
data class MapSite(val id: String, val ring: List<GeoPoint>, val color: String, val layer: Int = 1)

const val L2_COLOR = "#E08A00"
const val L3_COLOR = "#C62828"
data class MapPin(val id: String, val point: GeoPoint, val color: String)

/** What the camera should frame. Change [key] to re-trigger a move. */
data class CameraTarget(val points: List<GeoPoint>, val key: Any = points, val singleZoom: Double = 16.0)

/**
 * MapLibre GL + OpenStreetMap raster tiles (no API key, no billing), wrapped
 * for Compose. Sites are drawn as fill+outline, workers as coloured pins,
 * and an optional "draft" polygon/circle for the site editor.
 *
 * Note: tile.openstreetmap.org is a donated service with a fair-use policy;
 * for a large fleet, point [OSM_STYLE] at a commercial or self-hosted tile server.
 */
@Composable
fun OnSiteMap(
    modifier: Modifier = Modifier,
    sites: List<MapSite> = emptyList(),
    /** Inner layers shown on top while drawing an outer one (L1 while drawing L2, L1 + L2 while drawing L3). */
    reference: List<MapSite> = emptyList(),
    pins: List<MapPin> = emptyList(),
    /** A movement trail (oldest to newest) drawn as a line with a dot at each recorded point. */
    trail: List<GeoPoint> = emptyList(),
    draftRing: List<GeoPoint> = emptyList(),
    draftVertices: List<GeoPoint> = emptyList(),
    draftColor: String = "#1B6B4E",
    camera: CameraTarget? = null,
    onMapClick: ((GeoPoint) -> Unit)? = null,
    onPinClick: ((String) -> Unit)? = null,
    /** When true, map panning is paused and a finger stroke is traced into [onFreehandShape]. */
    freehand: Boolean = false,
    freehandColor: Color = Color(0xFF1B6B4E),
    onFreehandShape: ((List<GeoPoint>) -> Unit)? = null,
    /** Optional text shown next to each of [draftVertices] (same order), e.g. distance from the site. */
    vertexLabels: List<String> = emptyList(),
    /** When set, pressing on one of [draftVertices] and dragging moves it (index, new position). */
    onVertexDrag: ((Int, GeoPoint) -> Unit)? = null,
    /** Show +/- zoom buttons (pinch and double-tap always work too). */
    showZoomControls: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }
    var ready by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }
    var cameraTick by remember { mutableIntStateOf(0) } // bumps on every camera move so labels follow the map
    val clickHandler by rememberUpdatedState(onMapClick)
    val pinHandler by rememberUpdatedState(onPinClick)
    val vertexDragHandler by rememberUpdatedState(onVertexDrag)
    val currentVertices by rememberUpdatedState(draftVertices)
    val freehandOn by rememberUpdatedState(freehand)
    val labelsOn by rememberUpdatedState(vertexLabels.isNotEmpty())

    DisposableEffect(lifecycle, mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { mapView.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { mapView.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            map.uiSettings.isRotateGesturesEnabled = false
            map.uiSettings.isTiltGesturesEnabled = false
            map.uiSettings.isCompassEnabled = false
            map.setMinZoomPreference(MIN_ZOOM)
            map.setMaxZoomPreference(MAX_ZOOM) // OSM tiles stop at 19; beyond that they only blur
            map.setStyle(Style.Builder().fromJson(OSM_STYLE)) { style ->
                addLayers(style)
                map.addOnMapClickListener { ll ->
                    val p = map.projection.toScreenLocation(ll)
                    val r = 24f * context.resources.displayMetrics.density
                    val hit = map.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), LAYER_PINS)
                    val pinId = hit.firstOrNull()?.getStringProperty("id")
                    when {
                        pinId != null && pinHandler != null -> { pinHandler?.invoke(pinId); true }
                        clickHandler != null -> { clickHandler?.invoke(GeoPoint(ll.latitude, ll.longitude)); true }
                        else -> false
                    }
                }
                map.addOnCameraMoveListener { if (labelsOn) cameraTick++ }
                map.addOnCameraIdleListener { if (labelsOn) cameraTick++ }
                installVertexDrag(mapView, map, { if (freehandOn) null else vertexDragHandler }, { currentVertices })
                ready = map to style
            }
        }
    }

    LaunchedEffect(ready, sites) {
        ready?.second?.getSourceAs<GeoJsonSource>(SRC_SITES)?.setGeoJson(sitesGeoJson(sites))
    }
    LaunchedEffect(ready, reference) {
        ready?.second?.getSourceAs<GeoJsonSource>(SRC_REF)?.setGeoJson(sitesGeoJson(reference))
    }
    LaunchedEffect(ready, trail) {
        val src = ready?.second ?: return@LaunchedEffect
        src.getSourceAs<GeoJsonSource>(SRC_TRAIL)?.setGeoJson(trailJson(trail))
    }
    LaunchedEffect(ready, pins) {
        ready?.second?.getSourceAs<GeoJsonSource>(SRC_PINS)?.setGeoJson(pinsGeoJson(pins))
    }
    LaunchedEffect(ready, draftRing, draftVertices, draftColor) {
        val style = ready?.second ?: return@LaunchedEffect
        style.getLayerAs<FillLayer>("draft-fill")?.setProperties(PropertyFactory.fillColor(draftColor))
        style.getLayerAs<LineLayer>("draft-line")?.setProperties(PropertyFactory.lineColor(draftColor))
        style.getLayerAs<CircleLayer>("draft-pts")?.setProperties(PropertyFactory.circleStrokeColor(draftColor))
        style.getSourceAs<GeoJsonSource>(SRC_DRAFT)?.setGeoJson(draftGeoJson(draftRing))
        style.getSourceAs<GeoJsonSource>(SRC_DRAFT_PTS)?.setGeoJson(pinsGeoJson(
            draftVertices.mapIndexed { i, p -> MapPin("v$i", p, draftColor) }
        ))
    }
    LaunchedEffect(ready, camera?.key) {
        val map = ready?.first ?: return@LaunchedEffect
        // Framing a box before the view has a size throws; wait for layout first.
        var waited = 0
        while ((mapView.width == 0 || mapView.height == 0) && waited < 60) { delay(50); waited++ }
        val pts = camera?.points.orEmpty()
        runCatching {
            when {
                pts.isEmpty() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(DEFAULT.lat, DEFAULT.lng), 4.5))
                pts.size == 1 || pts.distinct().size == 1 ->
                    map.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(pts[0].lat, pts[0].lng), camera!!.singleZoom), 600)
                else -> {
                    val b = LatLngBounds.Builder().apply { pts.forEach { include(LatLng(it.lat, it.lng)) } }.build()
                    val pad = (56 * context.resources.displayMetrics.density).toInt()
                    val fit = map.getCameraForLatLngBounds(b, intArrayOf(pad, pad, pad, pad))
                    if (fit != null) {
                        // Cap the zoom so a tiny site doesn't slam the camera to street-corner level.
                        val z = fit.zoom.coerceIn(MIN_ZOOM, 18.0)
                        map.easeCamera(CameraUpdateFactory.newLatLngZoom(fit.target!!, z), 600)
                    } else map.easeCamera(CameraUpdateFactory.newLatLngBounds(b, pad), 600)
                }
            }
        }
    }

    Box(modifier.clipToBounds()) {
        AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize())
        val labelMap = ready?.first
        if (labelMap != null && vertexLabels.isNotEmpty() && draftVertices.size <= 80) {
            val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
            // key(cameraTick) re-runs this block whenever the map pans or zooms.
            key(cameraTick) { draftVertices.zip(vertexLabels).forEach { (p, label) ->
                val s = labelMap.projection.toScreenLocation(LatLng(p.lat, p.lng))
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Black,
                    modifier = Modifier
                        .offset { IntOffset(s.x.toInt() + gap, s.y.toInt() - 3 * gap) }
                        .background(Color.White.copy(alpha = 0.85f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            } }
        }
        if (freehand && ready != null) {
            FreehandOverlay(color = freehandColor) { stroke ->
                val map = ready?.first ?: return@FreehandOverlay
                val simplified = GeofenceMath.simplifyPath(
                    stroke.map { it.x.toDouble() to it.y.toDouble() },
                    tolerance = 3.0 * context.resources.displayMetrics.density,
                )
                val pts = simplified.map { (x, y) ->
                    map.projection.fromScreenLocation(PointF(x.toFloat(), y.toFloat())).let { GeoPoint(it.latitude, it.longitude) }
                }.let { if (it.size > 3 && it.first() == it.last()) it.dropLast(1) else it }
                if (pts.size >= 3) onFreehandShape?.invoke(pts)
            }
        }
        val zoomMap = ready?.first
        if (showZoomControls && zoomMap != null) {
            Column(
                Modifier.align(Alignment.CenterEnd).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmallFloatingActionButton(onClick = { zoomMap.animateCamera(CameraUpdateFactory.zoomIn()) }) { Icon(Icons.Filled.Add, "Zoom in") }
                SmallFloatingActionButton(onClick = { zoomMap.animateCamera(CameraUpdateFactory.zoomOut()) }) { Icon(Icons.Filled.Remove, "Zoom out") }
            }
        }
        Text(
            "© OpenStreetMap contributors",
            style = MaterialTheme.typography.labelSmall,
            color = Color.Black,
            modifier = Modifier.align(Alignment.BottomEnd)
                .background(Color.White.copy(alpha = 0.7f))
                .padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

/**
 * Lets the user grab a draft vertex and drag it. Touches that start more than
 * ~28 dp from every vertex fall through to MapLibre, so panning/zooming still works.
 */
@SuppressLint("ClickableViewAccessibility")
private fun installVertexDrag(
    mapView: MapView,
    map: MapLibreMap,
    handler: () -> ((Int, GeoPoint) -> Unit)?,
    vertices: () -> List<GeoPoint>,
) {
    val grab = 28f * mapView.resources.displayMetrics.density
    var dragging = -1
    mapView.setOnTouchListener { v, e ->
        val h = handler()
        // Never let a scrolling parent steal pan/pinch gestures from the map.
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            v.parent?.requestDisallowInterceptTouchEvent(true)
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = -1
                if (h != null && e.pointerCount == 1) {
                    var best = grab * grab
                    vertices().forEachIndexed { i, p ->
                        val s = map.projection.toScreenLocation(LatLng(p.lat, p.lng))
                        val d = (s.x - e.x) * (s.x - e.x) + (s.y - e.y) * (s.y - e.y)
                        if (d <= best) { best = d; dragging = i }
                    }
                }
                if (dragging >= 0) v.parent?.requestDisallowInterceptTouchEvent(true)
                dragging >= 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging >= 0 && h != null) {
                    val ll = map.projection.fromScreenLocation(PointF(e.x, e.y))
                    h(dragging, GeoPoint(ll.latitude, ll.longitude))
                    true
                } else false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = dragging >= 0
                dragging = -1
                was
            }
            else -> dragging >= 0
        }
    }
}

/** Captures one finger stroke, drawing it live, and hands back the screen points when lifted. */
@Composable
private fun FreehandOverlay(color: Color, onStroke: (List<Offset>) -> Unit) {
    val stroke = remember { mutableStateListOf<Offset>() }
    val density = LocalDensity.current
    Canvas(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { stroke.clear(); stroke.add(it) },
                onDrag = { change, _ -> change.consume(); stroke.add(change.position) },
                onDragEnd = { onStroke(stroke.toList()); stroke.clear() },
                onDragCancel = { stroke.clear() },
            )
        },
    ) {
        if (stroke.size > 1) {
            val path = Path().apply {
                moveTo(stroke[0].x, stroke[0].y)
                for (i in 1 until stroke.size) lineTo(stroke[i].x, stroke[i].y)
            }
            drawPath(path, color, style = Stroke(width = with(density) { 4.dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private fun addLayers(style: Style) {
    style.addSource(GeoJsonSource(SRC_SITES, EMPTY_FC))
    style.addSource(GeoJsonSource(SRC_DRAFT, EMPTY_FC))
    style.addSource(GeoJsonSource(SRC_DRAFT_PTS, EMPTY_FC))
    style.addSource(GeoJsonSource(SRC_PINS, EMPTY_FC))
    style.addSource(GeoJsonSource(SRC_REF, EMPTY_FC))
    style.addSource(GeoJsonSource(SRC_TRAIL, EMPTY_FC))
    val color = Expression.toColor(Expression.get("color"))
    val isOuter = Expression.gt(Expression.get("layer"), Expression.literal(1))
    style.addLayer(FillLayer("sites-fill", SRC_SITES).withProperties(
        PropertyFactory.fillColor(color),
        PropertyFactory.fillOpacity(Expression.switchCase(isOuter, Expression.literal(0.06f), Expression.literal(0.18f)))))
    style.addLayer(LineLayer("sites-outer-line", SRC_SITES).withFilter(isOuter).withProperties(
        PropertyFactory.lineColor(color), PropertyFactory.lineWidth(2.5f),
        PropertyFactory.lineDasharray(arrayOf(3f, 2f))))
    style.addLayer(LineLayer("sites-line", SRC_SITES).withFilter(Expression.not(isOuter)).withProperties(
        PropertyFactory.lineColor(color), PropertyFactory.lineWidth(2.5f)))
    style.addLayer(FillLayer("draft-fill", SRC_DRAFT).withProperties(
        PropertyFactory.fillColor("#1B6B4E"), PropertyFactory.fillOpacity(0.22f)))
    style.addLayer(LineLayer("draft-line", SRC_DRAFT).withProperties(
        PropertyFactory.lineColor("#1B6B4E"), PropertyFactory.lineWidth(3f),
        PropertyFactory.lineDasharray(arrayOf(2f, 1.5f))))
    style.addLayer(CircleLayer("draft-pts", SRC_DRAFT_PTS).withProperties(
        PropertyFactory.circleRadius(8f), PropertyFactory.circleColor("#FFFFFF"),
        PropertyFactory.circleStrokeColor("#1B6B4E"), PropertyFactory.circleStrokeWidth(3f)))
    // Inner layers drawn above the draft so they can never be hidden while an outer layer is being drawn.
    style.addLayer(FillLayer("ref-fill", SRC_REF).withProperties(
        PropertyFactory.fillColor(color), PropertyFactory.fillOpacity(0.15f)))
    style.addLayer(LineLayer("ref-line", SRC_REF).withProperties(
        PropertyFactory.lineColor(color), PropertyFactory.lineWidth(4f)))
    style.addLayer(LineLayer("trail-line", SRC_TRAIL).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString"))).withProperties(
        PropertyFactory.lineColor("#2D5DA8"), PropertyFactory.lineWidth(4f), PropertyFactory.lineOpacity(0.85f)))
    style.addLayer(CircleLayer("trail-dots", SRC_TRAIL).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point"))).withProperties(
        PropertyFactory.circleRadius(4.5f), PropertyFactory.circleColor("#FFFFFF"),
        PropertyFactory.circleStrokeColor("#2D5DA8"), PropertyFactory.circleStrokeWidth(2f)))
    style.addLayer(CircleLayer(LAYER_PINS, SRC_PINS).withProperties(
        PropertyFactory.circleRadius(9f), PropertyFactory.circleColor(color),
        PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(2.5f)))
}

private fun coord(p: GeoPoint) = String.format(Locale.US, "[%.7f,%.7f]", p.lng, p.lat)

private fun ringJson(ring: List<GeoPoint>): String {
    val closed = if (ring.first() == ring.last()) ring else ring + ring.first()
    return closed.joinToString(",", "[[", "]]") { coord(it) }
}

private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

// Outer layers first so inner boundaries are painted on top.
internal fun sitesGeoJson(sites: List<MapSite>): String = sites.filter { it.ring.size >= 3 }.sortedByDescending { it.layer }.joinToString(
    ",", "{\"type\":\"FeatureCollection\",\"features\":[", "]}",
) { s ->
    "{\"type\":\"Feature\",\"properties\":{\"id\":\"${esc(s.id)}\",\"color\":\"${s.color}\",\"layer\":${s.layer}}," +
        "\"geometry\":{\"type\":\"Polygon\",\"coordinates\":${ringJson(s.ring)}}}"
}

internal fun trailJson(trail: List<GeoPoint>): String {
    if (trail.isEmpty()) return EMPTY_FC
    val dots = trail.joinToString(",") { "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"Point\",\"coordinates\":${coord(it)}}}" }
    val line = if (trail.size >= 2) "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[${trail.joinToString(",") { coord(it) }}]}}," else ""
    return "{\"type\":\"FeatureCollection\",\"features\":[$line$dots]}"
}

internal fun pinsGeoJson(pins: List<MapPin>): String = pins.joinToString(
    ",", "{\"type\":\"FeatureCollection\",\"features\":[", "]}",
) { p ->
    "{\"type\":\"Feature\",\"properties\":{\"id\":\"${esc(p.id)}\",\"color\":\"${p.color}\"}," +
        "\"geometry\":{\"type\":\"Point\",\"coordinates\":${coord(p.point)}}}"
}

private fun draftGeoJson(ring: List<GeoPoint>): String = when {
    ring.size >= 3 -> "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"Polygon\",\"coordinates\":${ringJson(ring)}}}"
    ring.size == 2 -> "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[${coord(ring[0])},${coord(ring[1])}]}}"
    else -> EMPTY_FC
}

private const val SRC_SITES = "sites"
private const val SRC_PINS = "pins"
private const val SRC_DRAFT = "draft"
private const val SRC_DRAFT_PTS = "draft-pts"
private const val SRC_REF = "reference"
private const val SRC_TRAIL = "trail"
private const val LAYER_PINS = "pins-layer"
private const val EMPTY_FC = "{\"type\":\"FeatureCollection\",\"features\":[]}"
/** Fallback view when there's nothing to frame (centre of India). */
val DEFAULT = GeoPoint(20.5937, 78.9629)
private const val MIN_ZOOM = 3.0
private const val MAX_ZOOM = 19.0

private const val OSM_STYLE = """
{
  "version": 8,
  "sources": {
    "osm": {
      "type": "raster",
      "tiles": ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
      "tileSize": 256,
      "maxzoom": 19,
      "attribution": "© OpenStreetMap contributors"
    }
  },
  "layers": [ { "id": "osm", "type": "raster", "source": "osm" } ]
}
"""
