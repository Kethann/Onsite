package com.onsite.app.ui.owner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onsite.app.ui.common.EmptyState
import com.onsite.app.ui.common.LoadingState
import com.onsite.app.ui.common.StatusDot
import com.onsite.app.ui.common.formatDistance
import com.onsite.app.ui.common.relativeTime
import com.onsite.app.ui.theme.StatusColors

fun Dot.color(): Color = when (this) {
    Dot.GREEN -> StatusColors.Green
    Dot.AMBER -> StatusColors.Amber
    Dot.RED -> StatusColors.Red
    Dot.GREY -> StatusColors.Grey
}

fun Dot.hex(): String = when (this) {
    Dot.GREEN -> "#2E9D5B"; Dot.AMBER -> "#F0A202"; Dot.RED -> "#D93A3A"; Dot.GREY -> "#8A8F8C"
}

private enum class Filter(val label: String) { ALL("All"), ATTENTION("Needs attention"), ON_SITE("On site"), OFF("Inactive / not paired") }

private const val SEARCH_THRESHOLD = 6

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(vm: OwnerViewModel, onWorkerClick: (String) -> Unit, onAddWorker: () -> Unit) {
    val statuses by vm.statuses.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val latest by vm.latestVersion.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }

    val all = statuses
    when {
        all == null -> { LoadingState("Loading workers…"); return }
        all.isEmpty() -> {
            EmptyState(
                Icons.Filled.GroupAdd, "No workers yet",
                "Add your first worker to generate a pairing code for their phone.",
                "+ Add Worker", onAddWorker,
            )
            return
        }
    }
    val list = all!!.filter { s ->
        (query.isBlank() || s.worker.name.contains(query, true) || (s.site?.name?.contains(query, true) == true)) &&
            when (filter) {
                Filter.ALL -> true
                Filter.ATTENTION -> s.needsAttention
                Filter.ON_SITE -> s.dot == Dot.GREEN
                Filter.OFF -> s.dot == Dot.GREY
            }
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.refresh() }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            item { SummaryRow(all) }
            item { TrackingHoursCard(vm) }
            if (all.size >= SEARCH_THRESHOLD) {
                item {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        placeholder = { Text("Search workers or sites") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(Filter.entries) { f ->
                            FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) },
                                modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                }
            }
            if (list.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.SearchOff, null)
                    Text("No workers match", style = MaterialTheme.typography.bodyLarge)
                }
            }
            items(list, key = { it.worker.id }) { s ->
                val pending = latest != null && s.worker.deviceUid != null && (s.worker.appVersion ?: Int.MAX_VALUE) < latest!!
                WorkerCard(s, updatePending = pending, onClick = { onWorkerClick(s.worker.id) })
            }
        }
    }
}

@Composable
private fun SummaryRow(all: List<WorkerStatus>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Dot.GREEN to "On site", Dot.AMBER to "Near edge", Dot.RED to "Attention", Dot.GREY to "Inactive").forEach { (d, label) ->
            Card(Modifier.weight(1f)) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(d.color(), label, size = 10)
                        Spacer(Modifier.width(6.dp))
                        Text("${all.count { it.dot == d }}", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun WorkerCard(s: WorkerStatus, updatePending: Boolean = false, onClick: () -> Unit) {
    val w = s.worker
    Card(Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(s.dot.color(), s.reason, size = 16)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(w.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(s.reason, s.site?.name).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Updated ${relativeTime(w.lastUpdate).lowercase()}" + if (updatePending) " · App update pending" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (updatePending) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(distanceLabel(s.signedDistanceM), style = MaterialTheme.typography.labelLarge)
                w.lastBattery?.let { b ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            when { w.lastCharging == true -> Icons.Filled.BatteryChargingFull; b <= 15 -> Icons.Filled.BatteryAlert; else -> Icons.Filled.BatteryStd },
                            "Battery", Modifier.padding(end = 2.dp),
                            tint = if (b <= 15 && w.lastCharging != true) StatusColors.Red else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("$b%", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

fun distanceLabel(signed: Double?): String = when {
    signed == null -> "—"
    signed <= 0 -> "Inside"
    else -> "${formatDistance(signed)} out"
}
