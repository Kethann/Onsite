package com.onsite.app.ui.owner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Schedule
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.data.local.trackingSetting
import com.onsite.app.schedule.WorkerTracking
import com.onsite.app.geo.GeoPoint
import com.onsite.app.geo.GeofenceMath
import com.onsite.app.ui.common.StatusDot
import com.onsite.app.ui.common.relativeTime
import com.onsite.app.ui.map.CameraTarget
import com.onsite.app.ui.map.L2_COLOR
import com.onsite.app.ui.map.L3_COLOR
import com.onsite.app.ui.map.MapPin
import com.onsite.app.ui.map.MapSite
import com.onsite.app.ui.map.OnSiteMap

private val SITE_COLORS = listOf("#1B6B4E", "#3D6373", "#7A4E9E", "#B5651D", "#2D5DA8")

fun SiteEntity.ring(): List<GeoPoint> = when (type) {
    SiteType.CIRCLE -> GeofenceMath.circleToPolygon(GeoPoint(centerLat, centerLng), radiusM)
    SiteType.POLYGON -> polygon
}

/** Site boundaries (L1) plus any outer L2 / L3 layers. */
fun siteOverlays(sites: List<SiteEntity>) = sites.flatMapIndexed { i, s ->
    listOfNotNull(
        MapSite(s.id, s.ring(), SITE_COLORS[i % SITE_COLORS.size]),
        s.layer2.takeIf { it.size >= 3 }?.let { MapSite("${s.id}#L2", it, L2_COLOR, layer = 2) },
        s.layer3.takeIf { it.size >= 3 }?.let { MapSite("${s.id}#L3", it, L3_COLOR, layer = 3) },
    )
}

@Composable
fun MapScreen(vm: OwnerViewModel, focusWorkerId: String?) {
    val statuses by vm.statuses.collectAsState()
    val sites by vm.sites.collectAsState()
    val schedule by vm.schedule.collectAsState()
    var trackingList by rememberSaveable { mutableStateOf(false) }
    if (trackingList) WorkerTrackingDialog(vm, onClose = { trackingList = false })
    var selected by rememberSaveable(focusWorkerId) { mutableStateOf(focusWorkerId) }
    var focusId by rememberSaveable(focusWorkerId) { mutableStateOf(focusWorkerId) }
    var fitAll by remember { mutableIntStateOf(0) }
    // Movement history of one worker: 0 = last hour, 1 = today, 2 = 7 days.
    var historyFor by rememberSaveable { mutableStateOf<String?>(null) }
    var range by rememberSaveable { mutableIntStateOf(1) }
    var trail by remember { mutableStateOf<List<com.onsite.app.data.remote.OwnerRepository.TrailPoint>>(emptyList()) }
    LaunchedEffect(historyFor, range) {
        val id = historyFor
        trail = if (id == null) emptyList() else vm.loadTrail(id, trailStart(range))
    }
    LaunchedEffect(selected) { if (historyFor != null && historyFor != selected) historyFor = null }
    val trailPts = trail.map { GeoPoint(it.lat, it.lng) }
    // Opened from an alert (notification, pop-up or overview): ask that phone for a fresh fix straight away.
    // Silent on the worker's side. Pop-up already asks, so this mostly covers notification taps.
    var liveBase by remember { mutableStateOf<Pair<String, Long?>?>(null) } // workerId to lastUpdate when asked
    LaunchedEffect(focusWorkerId, statuses != null) {
        val w = statuses.orEmpty().firstOrNull { it.worker.id == focusWorkerId } ?: return@LaunchedEffect
        liveBase = w.worker.id to w.worker.lastUpdate
        // Skip if the phone reported in the last 2 minutes (saves its battery on repeated taps).
        if (System.currentTimeMillis() - (w.worker.lastUpdate ?: 0L) > 120_000L) vm.requestLive(w.worker.id, quiet = true)
    }

    val located = statuses.orEmpty().filter { it.worker.lastLat != null && it.worker.lastLng != null }
    val pins = located.map { MapPin(it.worker.id, GeoPoint(it.worker.lastLat!!, it.worker.lastLng!!), it.dot.hex()) }
    val focus = located.firstOrNull { it.worker.id == focusId }

    val camera = remember(focus?.worker?.id, fitAll, sites.isNotEmpty(), pins.isNotEmpty(), historyFor, range, trailPts.size) {
        if (trailPts.isNotEmpty()) CameraTarget(trailPts, key = "trail$historyFor$range${trailPts.size}")
        else if (focus != null && fitAll == 0) CameraTarget(listOf(GeoPoint(focus.worker.lastLat!!, focus.worker.lastLng!!)), key = "w${focus.worker.id}")
        else CameraTarget(sites.flatMap { it.ring() } + pins.map { it.point }, key = "all$fitAll${sites.isNotEmpty()}${pins.isNotEmpty()}")
    }

    Box(Modifier.fillMaxSize()) {
        OnSiteMap(
            modifier = Modifier.fillMaxSize(),
            sites = siteOverlays(sites),
            pins = pins,
            trail = trailPts,
            camera = camera,
            onPinClick = { selected = it },
            onMapClick = { selected = null },
        )
        SmallFloatingActionButton(
            onClick = { fitAll++ },
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        ) { Icon(Icons.Filled.ZoomOutMap, "Show everything") }

        Card(
            Modifier.align(Alignment.TopStart).padding(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
        ) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(Dot.GREEN to "OK", Dot.AMBER to "Attention", Dot.RED to "Out/offline").forEach { (d, l) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(d.color(), l, size = 10); Spacer(Modifier.width(4.dp))
                        Text(l, style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (sites.any { it.hasLayers }) {
                    listOf(L2_COLOR to "Amber zone", L3_COLOR to "Red line").forEach { (c, l) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(width = 14.dp, height = 3.dp).background(Color(android.graphics.Color.parseColor(c))))
                            Spacer(Modifier.width(4.dp))
                            Text(l, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        // Find a worker in one tap: chips sorted by who needs attention first.
        val list = statuses.orEmpty().filter { it.worker.deviceUid != null }
        if (list.isNotEmpty()) {
            androidx.compose.foundation.lazy.LazyRow(
                Modifier.align(Alignment.TopStart).padding(top = 64.dp, start = 12.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // First chip: every worker with their own tracking on/off switch.
                item {
                    val offCount = list.count { it.worker.trackingSetting == WorkerTracking.OFF }
                    androidx.compose.material3.AssistChip(
                        onClick = { trackingList = true },
                        label = { Text(if (offCount > 0) "Tracking · $offCount off" else "Tracking on/off") },
                        leadingIcon = { Icon(Icons.Filled.Schedule, null, Modifier.size(18.dp)) },
                        colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                        ),
                    )
                }
                items(list.size) { i ->
                    val w = list[i]
                    androidx.compose.material3.FilterChip(
                        selected = selected == w.worker.id,
                        onClick = { selected = w.worker.id; focusId = w.worker.id; fitAll = 0 },
                        label = { Text(if (w.worker.trackingSetting == WorkerTracking.OFF) "${w.worker.name} · off" else w.worker.name) },
                        leadingIcon = { StatusDot(w.dot.color(), w.reason, size = 10) },
                    )
                }
            }
        }

        val sel = statuses.orEmpty().firstOrNull { it.worker.id == selected }
        if (sel != null) {
            Card(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(sel.dot.color(), sel.reason, size = 16)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(sel.worker.name, style = MaterialTheme.typography.titleMedium)
                        if (sel.beyondRed) Text(
                            "LIVE: crossed the red line, updating about every 30 seconds",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error,
                        )
                        if (!sel.beyondRed && !sel.offline && sel.layer in 2..3) Text(
                            "LIVE: in the ${if (sel.layer == 2) "amber" else "red"} zone, updating about every minute",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error,
                        )
                        Text("${sel.reason} · ${distanceLabel(sel.signedDistanceM)}", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            listOfNotNull(
                                sel.site?.name,
                                sel.worker.lastBattery?.let { "Battery $it%" },
                                "Updated ${relativeTime(sel.worker.lastUpdate).lowercase()}" +
                                    if (sel.worker.lastSmsAt != null && sel.worker.lastSmsAt == sel.worker.lastUpdate) " (by SMS: no mobile data)" else "",
                                sel.worker.lastAccuracyM?.let { "±%.0f m".format(it) },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { selected = null }) { Icon(Icons.Filled.Close, "Close") }
                }
                val waiting = liveBase?.let { (id, base) -> id == sel.worker.id && sel.worker.lastUpdate == base } == true
                val got = liveBase?.let { (id, base) -> id == sel.worker.id && sel.worker.lastUpdate != base } == true
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    // This worker's own tracking switch.
                    val setting = sel.worker.trackingSetting
                    Text("Tracking", style = MaterialTheme.typography.labelLarge)
                    WorkerTrackingSelector(setting, Modifier.padding(vertical = 4.dp)) { vm.setWorkerTracking(listOf(sel.worker.id), it) }
                    Text(
                        trackingNowText(setting, schedule, System.currentTimeMillis()),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (setting == WorkerTracking.OFF) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.OutlinedButton(
                            onClick = {
                                liveBase = sel.worker.id to sel.worker.lastUpdate
                                vm.requestLive(sel.worker.id, quiet = true)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Locate now") }
                        androidx.compose.material3.Button(
                            onClick = {
                                liveBase = sel.worker.id to sel.worker.lastUpdate
                                vm.followLive(sel.worker.id)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Follow live · 15 min") }
                    }
                    val hint = when {
                        waiting -> "Asking the phone… usually under a minute"
                        got -> "Live location received"
                        else -> ""
                    }
                    if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val showing = historyFor == sel.worker.id
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        androidx.compose.material3.TextButton(onClick = { historyFor = if (showing) null else sel.worker.id }) {
                            Text(if (showing) "Hide history" else "Movement history")
                        }
                        if (showing) listOf("1 h", "Today", "7 days").forEachIndexed { i, l ->
                            androidx.compose.material3.FilterChip(selected = range == i, onClick = { range = i }, label = { Text(l) })
                        }
                    }
                    if (showing) Text(
                        if (trail.isEmpty()) "No movement recorded in this period. Only points near or outside the site border are kept."
                        else "${trail.size} points · ${java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(trail.first().at))}" +
                            " to ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(trail.last().at))}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (pins.isEmpty()) {
            Card(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)) {
                Text(
                    if (sites.isEmpty()) "No sites yet. Add one from the Sites tab."
                    else "No worker locations yet. Pins appear after a paired phone sends its first update.",
                    Modifier.padding(16.dp),
                )
            }
        }
    }
}

/** Start of the chosen history window (0 = last hour, 1 = today since midnight, 2 = last 7 days). */
private fun trailStart(range: Int): Long = when (range) {
    0 -> System.currentTimeMillis() - 60 * 60_000L
    1 -> java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    else -> System.currentTimeMillis() - 7 * 24 * 60 * 60_000L
}
