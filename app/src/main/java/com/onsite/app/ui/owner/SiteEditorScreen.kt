package com.onsite.app.ui.owner

import android.Manifest
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.horizontalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.geo.GeoPoint
import com.onsite.app.geo.GeofenceMath
import com.onsite.app.tracking.LocationProvider
import com.onsite.app.ui.common.MinTouch
import com.onsite.app.ui.common.formatDistance
import com.onsite.app.ui.map.CameraTarget
import com.onsite.app.ui.map.L2_COLOR
import com.onsite.app.ui.map.L3_COLOR
import com.onsite.app.ui.map.MapSite
import com.onsite.app.ui.map.OnSiteMap
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteEditorScreen(vm: OwnerViewModel, siteId: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sites by vm.sites.collectAsState()
    val existing = remember(siteId) { sites.firstOrNull { it.id == siteId } }

    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var type by remember { mutableStateOf(existing?.type ?: SiteType.CIRCLE) }
    var center by remember { mutableStateOf(existing?.takeIf { it.type == SiteType.CIRCLE }?.let { GeoPoint(it.centerLat, it.centerLng) }) }
    var radius by remember { mutableStateOf((existing?.radiusM ?: 150.0).toFloat()) }
    var buffer by remember { mutableStateOf((existing?.bufferM ?: 0.0).toFloat()) }
    val points = remember { mutableStateListOf<GeoPoint>().apply { existing?.polygon?.let { addAll(it) } } }
    val layer2 = remember { mutableStateListOf<GeoPoint>().apply { existing?.layer2?.let { addAll(it) } } }
    val layer3 = remember { mutableStateListOf<GeoPoint>().apply { existing?.layer3?.let { addAll(it) } } }
    var activeLayer by remember { mutableIntStateOf(1) }
    var freehand by remember { mutableStateOf(false) }
    // L2/L3 "Circle" tool: a ready-made ring around the site, instead of placing corners by hand.
    var ringTool by remember { mutableStateOf(false) }
    val ringRadius = remember { mutableStateMapOf<Int, Float>() } // layer -> ring radius
    val ringCentre = remember { mutableStateMapOf<Int, GeoPoint>() } // layer -> ring centre (may lie inside the green zone)
    var radiusEdits by remember { mutableIntStateOf(0) }
    var fitTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(radiusEdits) { if (radiusEdits > 0) { kotlinx.coroutines.delay(800); fitTick = radiusEdits } }
    var advanced by remember { mutableStateOf(existing != null && (existing.layer2.isNotEmpty() || existing.layer3.isNotEmpty())) }
    var cameraKey by remember { mutableIntStateOf(0) }
    var myLocation by remember { mutableStateOf<GeoPoint?>(null) }

    val initialCamera = remember {
        when {
            existing != null -> existing.ring() + existing.layer2 + existing.layer3
            sites.isNotEmpty() -> sites.flatMap { it.ring() }
            else -> emptyList()
        }
    }
    // After the radius is edited, re-frame so the whole circle stays visible (works for km-sized sites too).
    val camera = if (fitTick > 0 && type == SiteType.CIRCLE && center != null)
        CameraTarget(GeofenceMath.circleToPolygon(center!!, radius.toDouble()), key = "fit$fitTick")
    else myLocation?.let { CameraTarget(listOf(it), key = "me$cameraKey", singleZoom = 17.0) }
        ?: CameraTarget(initialCamera, key = "init")

    fun locate(markCentre: Boolean) {
        scope.launch {
            LocationProvider(context).currentFix(20_000)?.let {
                myLocation = GeoPoint(it.lat, it.lng); cameraKey++
                fitTick = 0 // let this move win over the earlier "fit the circle" framing
                // New circular site: tapping "my location" also marks the centre, so one tap is enough.
                if (markCentre && existing == null && type == SiteType.CIRCLE && center == null && activeLayer == 1) center = myLocation
            }
        }
    }
    LaunchedEffect(Unit) {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (existing == null && initialCamera.isEmpty() && granted) locate(markCentre = false)
    }
    fun useMyLocationAsCentre() {
        scope.launch {
            LocationProvider(context).currentFix(20_000)?.let {
                val p = GeoPoint(it.lat, it.lng)
                center = p; myLocation = p; cameraKey++; fitTick = 0
            }
        }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) locate(markCentre = true)
    }

    val ring: List<GeoPoint> = when (type) {
        SiteType.CIRCLE -> center?.let { GeofenceMath.circleToPolygon(it, radius.toDouble()) }.orEmpty()
        SiteType.POLYGON -> points.toList()
    }
    // The point list the map taps / finger strokes currently edit (null = L1 circle centre).
    val activePoints = when (activeLayer) {
        2 -> layer2
        3 -> layer3
        else -> if (type == SiteType.POLYGON) points else null
    }
    val activeRing = when (activeLayer) { 2 -> layer2.toList(); 3 -> layer3.toList(); else -> ring }
    val activeColor = when (activeLayer) { 2 -> L2_COLOR; 3 -> L3_COLOR; else -> "#1B6B4E" }
    // Layers not being edited are shown as normal overlays for reference.
    val ownLayers = listOfNotNull(
        ring.takeIf { activeLayer != 1 && it.size >= 3 }?.let { MapSite("edit#L1", it, "#1B6B4E") },
        layer2.toList().takeIf { activeLayer != 2 && it.size >= 3 }?.let { MapSite("edit#L2", it, L2_COLOR, layer = 2) },
        layer3.toList().takeIf { activeLayer != 3 && it.size >= 3 }?.let { MapSite("edit#L3", it, L3_COLOR, layer = 3) },
    )
    // Layers inside the one being drawn: always on top, with a bold outline (L1 for L2; L1 and L2 for L3).
    val reference = listOfNotNull(
        ring.takeIf { activeLayer > 1 && it.size >= 3 }?.let { MapSite("ref#L1", it, "#1B6B4E") },
        layer2.toList().takeIf { activeLayer > 2 && it.size >= 3 }?.let { MapSite("ref#L2", it, L2_COLOR) },
    )
    // Distance readings: every point is measured from the site centre (the pin, or the middle of a drawn L1).
    val siteCentre: GeoPoint? = when (type) {
        SiteType.CIRCLE -> center
        SiteType.POLYGON -> points.takeIf { it.isNotEmpty() }?.let { GeofenceMath.centroid(it) }
    }
    /** Where a ring for [layer] is centred: a point the owner placed (even inside the green zone), else the site centre. */
    fun ringCentreOf(layer: Int): GeoPoint? = ringCentre[layer] ?: siteCentre
    val ringToolActive = activeLayer > 1 && ringTool && !freehand
    val shownVertices: List<GeoPoint> = if (ringToolActive) listOfNotNull(ringCentreOf(activeLayer)) else activePoints?.toList() ?: listOfNotNull(center)
    fun reading(p: GeoPoint): String? = siteCentre?.let { c ->
        val d = GeofenceMath.haversineMeters(c, p)
        if (d < 1.0) null else "${formatDistance(d)} ${GeofenceMath.compass(GeofenceMath.bearingDeg(c, p))}"
    }
    val vertexLabels = shownVertices.mapIndexed { i, p ->
        if (ringToolActive) "Ring centre" else if (activePoints == null) "Centre" else listOfNotNull("P${i + 1}", reading(p)).joinToString(" · ")
    }
    fun layerRange(ring: List<GeoPoint>): String? {
        val c = siteCentre ?: return null
        if (ring.size < 3) return null
        val ds = ring.map { GeofenceMath.haversineMeters(c, it) }
        return "${formatDistance(ds.min())} – ${formatDistance(ds.max())}"
    }
    var showPoints by remember { mutableStateOf(false) }

    fun encloses(outer: List<GeoPoint>, inner: List<GeoPoint>) =
        outer.size < 3 || inner.size < 3 || inner.all { GeofenceMath.isPointInPolygon(it, outer) }
    val layerWarnings = listOfNotNull(
        "Draw L1 (the site boundary) first, so L2 and L3 can go around it.".takeIf { activeLayer > 1 && ring.size < 3 },
        "L2 doesn't fully surround the site boundary (L1).".takeIf { !encloses(layer2, ring) },
        "L3 doesn't fully surround ${if (layer2.size >= 3) "L2" else "the site boundary"}."
            .takeIf { !encloses(layer3, if (layer2.size >= 3) layer2 else ring) },
        "L2 needs at least 3 points (or clear it).".takeIf { layer2.size in 1..2 },
        "L3 needs at least 3 points (or clear it).".takeIf { layer3.size in 1..2 },
    )
    val valid = name.isNotBlank() && when (type) {
        SiteType.CIRCLE -> center != null
        SiteType.POLYGON -> points.size >= 3
    } && layer2.size !in 1..2 && layer3.size !in 1..2 &&
        encloses(layer2, ring) && encloses(layer3, if (layer2.size >= 3) layer2 else ring)

    // An outer layer can never sit inside the one before it: refuse corners that fall inside it.
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { kotlinx.coroutines.delay(3_000); notice = null } }
    fun innerOf(layer: Int): List<GeoPoint> = when (layer) {
        2 -> ring
        3 -> if (layer2.size >= 3) layer2.toList() else ring
        else -> emptyList()
    }
    fun allowed(p: GeoPoint): Boolean {
        val inner = innerOf(activeLayer)
        if (activeLayer < 2 || inner.size < 3 || !GeofenceMath.isPointInPolygon(p, inner)) return true
        notice = if (activeLayer == 2) "L2 must go around L1. Place the point outside the L1 boundary."
        else "L3 must go around ${if (layer2.size >= 3) "L2" else "L1"}. Place the point outside it."
        return false
    }

    /** Smallest ring radius that still goes around everything inside [layer]; null if the site isn't set up yet. */
    fun ringMin(layer: Int): Float? {
        val c = ringCentreOf(layer) ?: return null
        val inner = innerOf(layer)
        if (inner.size < 3) return null
        return kotlin.math.ceil(inner.maxOf { GeofenceMath.haversineMeters(c, it) }).toFloat()
    }
    fun applyRing(layer: Int, r: Float) {
        val c = ringCentreOf(layer) ?: return
        ringRadius[layer] = r
        (if (layer == 2) layer2 else layer3).apply { clear(); addAll(GeofenceMath.circleToPolygon(c, r.toDouble())) }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1.5f)) {
            OnSiteMap(
                modifier = Modifier.fillMaxSize(),
                sites = siteOverlays(sites.filter { it.id != siteId }) + ownLayers.filter { l -> reference.none { it.id.substringAfter('#') == l.id.substringAfter('#') } },
                reference = reference,
                draftRing = activeRing,
                draftColor = activeColor,
                draftVertices = shownVertices,
                vertexLabels = vertexLabels,
                camera = camera,
                onMapClick = { p ->
                    if (ringToolActive) {
                        // The ring centre may be anywhere (even inside the green zone); the edge is kept outside by the radius minimum.
                        ringCentre[activeLayer] = p
                        ringMin(activeLayer)?.let { applyRing(activeLayer, maxOf(ringRadius[activeLayer] ?: (it + 100f), it)) }
                    } else if (activePoints == null) center = p
                    else if (allowed(p)) activePoints.add(p)
                },
                onVertexDrag = { i, p ->
                    if (ringToolActive) {
                        ringCentre[activeLayer] = p
                        ringMin(activeLayer)?.let { applyRing(activeLayer, maxOf(ringRadius[activeLayer] ?: (it + 100f), it)) }
                    } else if (activePoints == null) center = p
                    else if (i in activePoints.indices && allowed(p)) activePoints[i] = p
                },
                freehand = freehand,
                freehandColor = Color(android.graphics.Color.parseColor(activeColor)),
                onFreehandShape = { pts ->
                    if (activeLayer == 1) { type = SiteType.POLYGON; points.clear(); points.addAll(pts) }
                    else if (pts.all { allowed(it) }) activePoints?.apply { clear(); addAll(pts) }
                    freehand = false
                },
            )
            Card(
                Modifier.align(Alignment.TopStart).padding(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
            ) {
                Text(
                    notice ?: ("L$activeLayer · " + when {
                        freehand -> "Draw the boundary with your finger"
                        activePoints == null -> if (center == null) "Tap the map to set the site centre" else "Tap or drag to move the centre"
                        activePoints.size < 3 -> "Tap to add corners · ${activePoints.size} of min 3"
                        else -> "Tap to add · drag a point to adjust · ${activePoints.size} points"
                    }),
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge,
                )
            }
            Column(Modifier.align(Alignment.TopEnd).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallFloatingActionButton(
                    onClick = { permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                ) { Icon(Icons.Filled.MyLocation, "Go to my location") }
                SmallFloatingActionButton(
                    onClick = { freehand = !freehand },
                    containerColor = if (freehand) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = if (freehand) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                ) { Icon(Icons.Filled.Draw, if (freehand) "Stop drawing" else "Draw with finger") }
            }
            Row(Modifier.align(Alignment.BottomStart).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    freehand -> Button(onClick = { freehand = false }, modifier = Modifier.heightIn(min = MinTouch)) {
                        Icon(Icons.Filled.Clear, null); Spacer(Modifier.width(6.dp)); Text("Cancel drawing")
                    }
                    activePoints != null && activePoints.isNotEmpty() -> {
                        Button(onClick = { activePoints.removeAt(activePoints.lastIndex) }, modifier = Modifier.heightIn(min = MinTouch)) {
                            Icon(Icons.AutoMirrored.Filled.Undo, null); Spacer(Modifier.width(6.dp)); Text("Undo point")
                        }
                        OutlinedButton(onClick = { activePoints.clear() }, modifier = Modifier.heightIn(min = MinTouch)) {
                            Icon(Icons.Filled.Clear, null); Spacer(Modifier.width(6.dp)); Text("Clear L$activeLayer")
                        }
                    }
                    activePoints == null && center != null -> OutlinedButton(onClick = { center = null }, modifier = Modifier.heightIn(min = MinTouch)) {
                        Icon(Icons.Filled.Clear, null); Spacer(Modifier.width(6.dp)); Text("Clear centre")
                    }
                }
            }
        }

        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            OutlinedTextField(name, { name = it.take(60) }, label = { Text("Site name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.padding(6.dp))
            // One tool row for every layer: Circle (centre + radius, or a ready-made ring for L2/L3),
            // Points (tap corners, drag to adjust) and Freehand (draw with a finger).
            val tool = when {
                freehand -> 2
                activeLayer == 1 -> if (type == SiteType.CIRCLE) 0 else 1
                ringTool -> 0
                else -> 1
            }
            Text("Tool for L$activeLayer", style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Circle", "Points", "Freehand").forEachIndexed { i, label ->
                    SegmentedButton(
                        tool == i,
                        {
                            when (i) {
                                0 -> {
                                    freehand = false
                                    if (activeLayer == 1) type = SiteType.CIRCLE
                                    else {
                                        ringTool = true
                                        ringMin(activeLayer)?.let { applyRing(activeLayer, ringRadius[activeLayer] ?: (it + 100f)) }
                                    }
                                }
                                1 -> { freehand = false; ringTool = false; if (activeLayer == 1) type = SiteType.POLYGON }
                                else -> { freehand = true; ringTool = false }
                            }
                        },
                        SegmentedButtonDefaults.itemShape(i, 3),
                    ) { Text(label) }
                }
            }
            Spacer(Modifier.padding(4.dp))
            when (tool) {
                0 -> if (activeLayer == 1) {
                    Text("Tap the map to set the centre, then choose the radius.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = { useMyLocationAsCentre() }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                        Icon(Icons.Filled.MyLocation, null); Spacer(Modifier.width(8.dp)); Text("Use my location as the centre")
                    }
                    Spacer(Modifier.padding(4.dp))
                    DistanceInput(
                        "Radius", radius, { radius = it; radiusEdits++ }, 25f, 100_000f,
                        listOf(100f, 250f, 500f, 1000f, 5000f, 10_000f),
                        hint = "Type a value in m or km (25 m – 100 km), or tap a quick size.",
                    )
                    androidx.compose.material3.Slider(
                        value = radius.coerceIn(25f, 2000f),
                        onValueChange = { radius = it.roundToInt().toFloat(); radiusEdits++ },
                        valueRange = 25f..2000f,
                    )
                    Text("Slide for 25 m to 2 km. Type a larger value above.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val innerName = if (activeLayer == 2 || layer2.size < 3) "L1" else "L2"
                    val min = ringMin(activeLayer)
                    Text("Tap the map to place the ring centre. It can be inside the green zone, but the ring edge always stays outside $innerName.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (min == null) {
                        Text("Set the site centre and draw L1 first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    } else {
                        val r = (ringRadius[activeLayer] ?: (min + 100f)).coerceAtLeast(min)
                        DistanceInput(
                            "Radius from the site centre", r, { applyRing(activeLayer, it.coerceAtLeast(min)) }, min, 100_000f,
                            listOf(min + 50f, min + 100f, min + 200f, min + 500f, min + 1000f),
                            hint = "At least ${formatDistance(min.toDouble())} (just outside $innerName). Tap a quick size or type a value.",
                        )
                        androidx.compose.material3.Slider(
                            value = r.coerceIn(min, min + 2000f),
                            onValueChange = { applyRing(activeLayer, it.roundToInt().toFloat()) },
                            valueRange = min..(min + 2000f),
                        )
                        Text("Slide up to 2 km beyond $innerName, or type a larger value. The radius can't go below the point where the ring touches $innerName.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (ringCentre[activeLayer] != null) TextButton(onClick = {
                            ringCentre.remove(activeLayer)
                            ringMin(activeLayer)?.let { applyRing(activeLayer, ringRadius[activeLayer] ?: (it + 100f)) }
                        }) { Text("Use the site centre again") }
                    }
                }
                1 -> Text(
                    "Tap the map to add corners. Drag a corner to move it. Use Undo or Clear on the map.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Text(
                    "Press on the map and drag to draw the shape. Lift your finger to finish; you can then adjust the corners.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.padding(6.dp))
            layerWarnings.forEach {
                Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.padding(6.dp))
            TextButton(onClick = { advanced = !advanced; if (!advanced) activeLayer = 1 }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (advanced) "Hide advanced options" else "Advanced: outer warning zones, GPS tolerance, distances")
            }
            if (advanced) {
            val minL2 = run { ringMin(2) }
            OutlinedButton(
                enabled = minL2 != null,
                onClick = {
                    ringMin(2)?.let { applyRing(2, it + 100f) }
                    ringMin(3)?.let { applyRing(3, it + 200f) }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
            ) { Text("Create L2 and L3 zones automatically") }
            Text(
                "Adds an amber ring 100 m outside the site and a red ring 200 m further out. You can change them below.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.padding(4.dp))
            Text("Editing layer", style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(1 to "L1 · Site", 2 to "L2", 3 to "L3").forEachIndexed { i, (l, label) ->
                    val count = when (l) { 2 -> layer2.size; 3 -> layer3.size; else -> -1 }
                    SegmentedButton(activeLayer == l, { activeLayer = l }, SegmentedButtonDefaults.itemShape(i, 3)) {
                        Text(if (count > 0) "$label ✓" else label)
                    }
                }
            }
            Text(
                when (activeLayer) {
                    1 -> "L1 is the site itself. Workers inside it are on site."
                    2 -> "L2 is the first outer zone. A worker entering it gets a notification (not a red alert). Optional."
                    else -> "L3 is the outer zone. Entering it sends a notification; going beyond it raises a critical alert. Optional."
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Distance summary for every layer, measured from the site centre.
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Distances from site centre", style = MaterialTheme.typography.titleSmall)
                    if (siteCentre == null) {
                        Text("Set the site (L1) first to see distances.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text(
                            "Centre: %.6f, %.6f".format(siteCentre.lat, siteCentre.lng),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val l1 = if (type == SiteType.CIRCLE) "radius ${formatDistance(radius.toDouble())}" else layerRange(points) ?: "not drawn"
                        listOf(
                            "L1 · Site" to l1,
                            "L2" to (layerRange(layer2) ?: "not set"),
                            "L3" to (layerRange(layer3) ?: "not set"),
                        ).forEach { (k, v) ->
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Text(v, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (activePoints != null && activePoints.isNotEmpty()) {
                            TextButton(onClick = { showPoints = !showPoints }) {
                                Text(if (showPoints) "Hide L$activeLayer points" else "Show all ${activePoints.size} L$activeLayer points")
                            }
                            if (showPoints) activePoints.forEachIndexed { i, p ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    Text("P${i + 1}", Modifier.width(40.dp), style = MaterialTheme.typography.bodySmall)
                                    Text(reading(p) ?: "at centre", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                    Text("%.6f, %.6f".format(p.lat, p.lng), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.padding(4.dp))
            DistanceInput(
                "Boundary tolerance", buffer, { buffer = it }, 0f, 50_000f,
                listOf(0f, 20f, 50f, 100f, 500f, 1000f),
                hint = "Allows for GPS drift. Workers within this distance of the edge show as amber. Up to 50 km.",
            )
            }
            Spacer(Modifier.padding(8.dp))
            Button(
                enabled = valid,
                onClick = {
                    val c = center ?: (if (points.isNotEmpty()) GeofenceMath.centroid(points) else GeoPoint(0.0, 0.0))
                    vm.saveSite(
                        SiteEntity(
                            id = existing?.id ?: "",
                            ownerId = existing?.ownerId ?: "",
                            name = name.trim(), type = type,
                            centerLat = c.lat, centerLng = c.lng,
                            radiusM = radius.toDouble(), bufferM = buffer.toDouble(),
                            polygon = if (type == SiteType.POLYGON) points.toList() else emptyList(),
                            // Shift hours were removed; the stored columns are kept only to avoid a DB migration.
                            shiftStartMin = existing?.shiftStartMin ?: 0, shiftEndMin = existing?.shiftEndMin ?: 0, updatedAt = 0,
                            layer2 = layer2.toList().takeIf { it.size >= 3 }.orEmpty(),
                            layer3 = layer3.toList().takeIf { it.size >= 3 }.orEmpty(),
                        ),
                        onSaved = onDone,
                    )
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(if (existing == null) "Create site" else "Save changes") }
        }
    }

}

/** Distance entry in metres or kilometres (stored as metres), with one-tap preset sizes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DistanceInput(
    label: String,
    meters: Float,
    onChange: (Float) -> Unit,
    min: Float,
    max: Float,
    presets: List<Float>,
    hint: String,
) {
    fun fmt(m: Float, km: Boolean): String =
        if (km) "%.3f".format(java.util.Locale.US, m / 1000f).trimEnd('0').trimEnd('.') else m.roundToInt().toString()

    var km by remember { mutableStateOf(meters >= 1000f) }
    var text by remember { mutableStateOf(fmt(meters, km)) }
    var lastEmitted by remember { mutableStateOf(meters) }
    // A preset (or any outside change) rewrites the field; the user's own typing does not.
    LaunchedEffect(meters) { if (kotlin.math.abs(meters - lastEmitted) > 0.5f) { text = fmt(meters, km); lastEmitted = meters } }

    val parsed = text.toFloatOrNull()?.let { it * if (km) 1000f else 1f }
    val invalid = parsed == null || parsed < min || parsed > max
    val unitLabel = if (km) "km" else "m"

    Text("$label: ${formatDistance(meters.toDouble())}", style = MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            text,
            { v ->
                val clean = v.filter { it.isDigit() || it == '.' }.take(9)
                text = clean
                clean.toFloatOrNull()?.let { x ->
                    val m = (x * if (km) 1000f else 1f).coerceIn(min, max)
                    lastEmitted = m; onChange(m)
                }
            },
            label = { Text(unitLabel) }, singleLine = true, isError = invalid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = { Text(if (invalid) "Allowed: ${formatDistance(min.toDouble())} – ${formatDistance(max.toDouble())}" else "") },
            modifier = Modifier.weight(1f),
        )
        SingleChoiceSegmentedButtonRow(Modifier.width(132.dp).padding(top = 8.dp)) {
            SegmentedButton(!km, { km = false; text = fmt(meters, false) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("m") }
            SegmentedButton(km, { km = true; text = fmt(meters, true) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("km") }
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEach { p ->
            FilterChip(
                selected = kotlin.math.abs(meters - p) < 0.5f,
                onClick = { onChange(p); if (p >= 1000f) km = true else if (p < 100f) km = false },
                label = { Text(formatDistance(p.toDouble())) },
            )
        }
    }
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
