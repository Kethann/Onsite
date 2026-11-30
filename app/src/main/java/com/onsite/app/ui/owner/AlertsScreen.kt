package com.onsite.app.ui.owner

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertSeverity
import com.onsite.app.data.local.AlertType
import com.onsite.app.ui.common.EmptyState
import com.onsite.app.ui.common.LoadingState
import com.onsite.app.ui.theme.StatusColors
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun AlertType.icon(): ImageVector = when (this) {
    AlertType.ZONE_EXIT, AlertType.BEYOND_LAYERS, AlertType.MASS_MOVEMENT -> Icons.Filled.ExitToApp
    AlertType.LAYER_2, AlertType.LAYER_3 -> Icons.Filled.Layers
    AlertType.ZONE_ENTER -> Icons.Filled.Login
    AlertType.GPS_DISABLED, AlertType.PERMISSION_REVOKED -> Icons.Filled.LocationOff
    AlertType.GPS_ENABLED -> Icons.Filled.LocationOn
    AlertType.DEVICE_SHUTDOWN -> Icons.Filled.PowerSettingsNew
    AlertType.DEVICE_REBOOTED -> Icons.Filled.RestartAlt
    AlertType.ADMIN_DISABLED -> Icons.Filled.Shield
    AlertType.BATTERY_LOW, AlertType.BATTERY_CRITICAL -> Icons.Filled.BatteryAlert
    AlertType.DEVICE_OFFLINE -> Icons.Filled.CloudOff
    AlertType.SETUP_DONE -> Icons.Filled.LocationOn
    AlertType.LOCATION_UNAVAILABLE, AlertType.MOCK_LOCATION -> Icons.Filled.LocationOff
    AlertType.APP_UPDATED -> Icons.Filled.RestartAlt
    AlertType.UPDATES_BLOCKED -> Icons.Filled.Shield
    AlertType.BATTERY_RESTRICTED -> Icons.Filled.BatteryAlert
}

/** Filter groups keep the chip row short. */
private enum class AlertFilter(val label: String, val types: Set<AlertType>?) {
    ALL("All", null),
    ZONE("Zone", setOf(AlertType.ZONE_EXIT, AlertType.ZONE_ENTER, AlertType.LAYER_2, AlertType.LAYER_3, AlertType.BEYOND_LAYERS, AlertType.MASS_MOVEMENT)),
    LOCATION("Location off", setOf(AlertType.GPS_DISABLED, AlertType.GPS_ENABLED, AlertType.PERMISSION_REVOKED,
        AlertType.LOCATION_UNAVAILABLE, AlertType.MOCK_LOCATION)),
    DEVICE("Device", setOf(AlertType.DEVICE_SHUTDOWN, AlertType.DEVICE_REBOOTED, AlertType.ADMIN_DISABLED, AlertType.DEVICE_OFFLINE,
        AlertType.SETUP_DONE, AlertType.APP_UPDATED, AlertType.UPDATES_BLOCKED)),
    BATTERY("Battery", setOf(AlertType.BATTERY_LOW, AlertType.BATTERY_CRITICAL, AlertType.BATTERY_RESTRICTED)),
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AlertsScreen(vm: OwnerViewModel, onAlertClick: (String) -> Unit) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val alerts by vm.alerts.collectAsState()
    var filter by rememberSaveable { mutableStateOf(AlertFilter.ALL) }

    // Viewing the feed clears the badge (after a beat, so unread items are visible first).
    LaunchedEffect(Unit) { delay(1_500); vm.markAllRead() }

    val all = alerts ?: run { LoadingState("Loading alerts…"); return }
    val list = all.filter { filter.types == null || it.type in filter.types!! }
    val groups = list.groupBy { dayLabel(it.createdAt) }

    if (confirmClear) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Remove all alerts?") },
        text = { Text("This clears the whole list and the alerts waiting in your notification bar. New alerts will still arrive.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { confirmClear = false; vm.clearAlerts() }) { Text("Remove all") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(AlertFilter.entries) { f ->
                val count = if (f.types == null) all.size else all.count { it.type in f.types }
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text("${f.label} ($count)") },
                    modifier = Modifier.heightIn(min = 48.dp))
            }
        }
        if (all.isNotEmpty()) androidx.compose.material3.TextButton(
            onClick = { confirmClear = true }, modifier = Modifier.padding(end = 8.dp),
        ) { Text("Clear all") }
        }
        if (list.isEmpty()) {
            EmptyState(Icons.Filled.NotificationsNone, "No alerts", "Zone exits, devices switched off and other events will show up here.")
            return
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            groups.forEach { (day, items) ->
                stickyHeader(key = "h-$day") {
                    Text(
                        day, style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(items, key = { it.id }) { a ->
                    val dismiss = androidx.compose.material3.rememberSwipeToDismissBoxState(
                        confirmValueChange = { v ->
                            if (v != androidx.compose.material3.SwipeToDismissBoxValue.Settled) { vm.deleteAlert(a.id); true } else false
                        },
                    )
                    androidx.compose.material3.SwipeToDismissBox(
                        state = dismiss,
                        modifier = Modifier.animateItem(),
                        backgroundContent = {
                            Row(
                                Modifier.fillMaxSize().background(StatusColors.Red).padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Icon(Icons.Filled.Delete, "Remove", tint = androidx.compose.ui.graphics.Color.White)
                                Icon(Icons.Filled.Delete, null, tint = androidx.compose.ui.graphics.Color.White)
                            }
                        },
                    ) {
                        Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                            AlertRow(a, onClick = { vm.markRead(a.id); a.workerId?.let(onAlertClick) })
                            HorizontalDivider(Modifier.padding(start = 64.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertRow(a: AlertEventEntity, onClick: () -> Unit) {
    val tint = when (a.severity) {
        AlertSeverity.CRITICAL -> StatusColors.Red
        AlertSeverity.WARNING -> StatusColors.Amber
        AlertSeverity.INFO -> StatusColors.Green
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = tint.copy(alpha = 0.15f))) {
            Icon(a.type.icon(), a.type.label, Modifier.padding(8.dp), tint = tint)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(a.type.label, style = MaterialTheme.typography.titleSmall,
                fontWeight = if (a.read) FontWeight.Normal else FontWeight.Bold)
            Text(a.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(a.createdAt)), style = MaterialTheme.typography.labelMedium)
            if (a.smsSent) Text("SMS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

private fun dayLabel(t: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = t }
    val today = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    fun same(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    return when {
        same(c, today) -> "Today"
        same(c, yesterday) -> "Yesterday"
        else -> SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date(t))
    }
}
