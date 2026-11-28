package com.onsite.app.ui.owner

import android.Manifest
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
    var buffer by remember { mutableStateOf((existing?.bufferM ?: 20.0).toFloat()) }
    val points = remember { mutableStateListOf<GeoPoint>().apply { existing?.polygon?.let { addAll(it) } } }
    val layer2 = remember { mutableStateListOf<GeoPoint>().apply { existing?.layer2?.let { addAll(it) } } }
    val layer3 = remember { mutableStateListOf<GeoPoint>().apply { existing?.layer3?.let { addAll(it) } } }
    var activeLayer by remember { mutableIntStateOf(1) }
    var freehand by remember { mutableStateOf(false) }
    var cameraKey by remember { mutableIntStateOf(0) }
    var myLocation by remember { mutableStateOf<GeoPoint?>(null) }

    val initialCamera = remember {
        when {
            existing != null -> existing.ring() + existing.layer2 + existing.layer3
            sites.isNotEmpty() -> sites.flatMap { it.ring() }
            else -> emptyList()
        }
    }
    val camera = myLocation?.let { CameraTarget(listOf(it), key = "me$cameraKey", singleZoom = 17.0) }
        ?: CameraTarget(initialCamera, key = "init")

    val locate: () -> Unit = {
        scope.launch {
            LocationProvider(context).currentFix(20_000)?.let { myLocation = GeoPoint(it.lat, it.lng); cameraKey++ }
        }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) locate()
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
    // Distance readings: every point is measured from the site centre (the pin, or the middle of a drawn L1).
    val siteCentre: GeoPoint? = when (type) {
        SiteType.CIRCLE -> center
        SiteType.POLYGON -> points.takeIf { it.isNotEmpty() }?.let { GeofenceMath.centroid(it) }
    }
    val shownVertices: List<GeoPoint> = activePoints?.toList() ?: listOfNotNull(center)
    fun reading(p: GeoPoint): String? = siteCentre?.let { c ->
        val d = GeofenceMath.haversineMeters(c, p)
        if (d < 1.0) null else "${formatDistance(d)} ${GeofenceMath.compass(GeofenceMath.bearingDeg(c, p))}"
    }
    val vertexLabels = shownVertices.mapIndexed { i, p ->
        if (activePoints == null) "Centre" else listOfNotNull("P${i + 1}", reading(p)).joinToString(" · ")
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
        "L2 doesn't fully surround the site boundary (L1).".takeIf { !encloses(layer2, ring) },
        "L3 doesn't fully surround ${if (layer2.size >= 3) "L2" else "the site boundary"}."
            .takeIf { !encloses(layer3, if (layer2.size >= 3) layer2 else ring) },
        "L2 needs at least 3 points (or clear it).".takeIf { layer2.size in 1..2 },
        "L3 needs at least 3 points (or clear it).".takeIf { layer3.size in 1..2 },
    )
    val valid = name.isNotBlank() && when (type) {
        SiteType.CIRCLE -> center != null
        SiteType.POLYGON -> points.size >= 3
    } && layer2.size !in 1..2 && layer3.size !in 1..2

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            OnSiteMap(
                modifier = Modifier.fillMaxSize(),
                sites = siteOverlays(sites.filter { it.id != siteId }) + ownLayers,
                draftRing = activeRing,
                draftColor = activeColor,
                draftVertices = shownVertices,
                vertexLabels = vertexLabels,
                camera = camera,
                onMapClick = { p -> if (activePoints == null) center = p else activePoints.add(p) },
                onVertexDrag = { i, p ->
                    if (activePoints == null) center = p
                    else if (i in activePoints.indices) activePoints[i] = p
                },
                freehand = freehand,
                freehandColor = Color(android.graphics.Color.parseColor(activeColor)),
                onFreehandShape = { pts ->
                    if (activeLayer == 1) { type = SiteType.POLYGON; points.clear(); points.addAll(pts) }
                    else activePoints?.apply { clear(); addAll(pts) }
                    freehand = false
                },
            )
            Card(
                Modifier.align(Alignment.TopStart).padding(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
            ) {
                Text(
                    "L$activeLayer · " + when {
                        freehand -> "Draw the boundary with your finger"
                        activePoints == null -> if (center == null) "Tap the map to set the site centre" else "Tap or drag to move the centre"
                        activePoints.size < 3 -> "Tap to add corners · ${activePoints.size} of min 3"
                        else -> "Tap to add · drag a point to adjust · ${activePoints.size} points"
                    },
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
            if (activePoints != null && activePoints.isNotEmpty() && !freehand) {
                Row(Modifier.align(Alignment.BottomStart).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { activePoints.removeAt(activePoints.lastIndex) }, modifier = Modifier.heightIn(min = MinTouch)) {
                        Icon(Icons.AutoMirrored.Filled.Undo, null); Spacer(Modifier.width(6.dp)); Text("Undo point")
                    }
                    OutlinedButton(onClick = { activePoints.clear() }, modifier = Modifier.heightIn(min = MinTouch)) {
                        Icon(Icons.Filled.Clear, null); Spacer(Modifier.width(6.dp)); Text("Clear L$activeLayer")
                    }
                }
            }
        }

        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            OutlinedTextField(name, { name = it.take(60) }, label = { Text("Site name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.padding(6.dp))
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
                    2 -> "L2 is the first outer zone. A worker entering it raises a warning. Optional."
                    else -> "L3 is the outer zone. Entering it warns; going beyond it raises a critical alert. Optional."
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
            layerWarnings.forEach {
                Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.padding(6.dp))
            if (activeLayer == 1) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(type == SiteType.CIRCLE, { type = SiteType.CIRCLE }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Circle") }
                SegmentedButton(type == SiteType.POLYGON, { type = SiteType.POLYGON }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Draw shape") }
            }
            Spacer(Modifier.padding(6.dp))
            if (activeLayer == 1 && type == SiteType.CIRCLE) {
                Text("Radius: ${radius.roundToInt()} m", style = MaterialTheme.typography.titleSmall)
                Slider(value = radius, onValueChange = { radius = (it / 5).roundToInt() * 5f }, valueRange = 25f..2000f)
            }
            Text("Boundary tolerance: ${buffer.roundToInt()} m", style = MaterialTheme.typography.titleSmall)
            Text("Allows for GPS drift. Workers within this distance of the edge show as amber.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(value = buffer, onValueChange = { buffer = it.roundToInt().toFloat() }, valueRange = 0f..150f)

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
                            // Shift hours are off for now (ShiftWindow.ENABLED); keep any stored values.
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
