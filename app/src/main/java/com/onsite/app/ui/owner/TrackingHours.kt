package com.onsite.app.ui.owner

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.onsite.app.schedule.TrackingSchedule
import com.onsite.app.schedule.TrackingSchedule.Mode
import com.onsite.app.ui.common.MinTouch

/**
 * The one place the owner decides WHEN workers' phones track. Shown on Home and in Settings.
 * Default is "All day, every day"; everything else is optional and can be changed back at any time.
 */
@Composable
fun TrackingHoursCard(vm: OwnerViewModel, modifier: Modifier = Modifier) {
    val schedule by vm.schedule.collectAsState()
    var editing by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val on = schedule.isActive(now)

    if (editing) TrackingHoursDialog(
        initial = schedule,
        onCancel = { editing = false },
        onSave = { s, fail -> vm.saveSchedule(s) { err -> if (err == null) editing = false; fail(err) } },
    )

    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Schedule, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Tracking hours", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    if (on) "● Tracking now" else "● Paused",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(schedule.summary(now), style = MaterialTheme.typography.bodyLarge)
            if (schedule.mode != Mode.ALWAYS) Text(
                if (schedule.borderAlerts) "Outside these hours you still get an alert if a worker crosses the border."
                else "Outside these hours nothing is tracked and no alerts are sent.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (schedule.mode != Mode.ALWAYS) {
                Text("Track now for:", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 4).forEach { h ->
                        FilledTonalButton(
                            onClick = { vm.saveSchedule(schedule.copy(timerUntil = System.currentTimeMillis() + h * 3_600_000L)) },
                            modifier = Modifier.weight(1f).heightIn(min = MinTouch),
                        ) { Text("$h h") }
                    }
                    if (now < schedule.timerUntil) OutlinedButton(
                        onClick = { vm.saveSchedule(schedule.copy(timerUntil = 0L)) },
                        modifier = Modifier.weight(1f).heightIn(min = MinTouch),
                    ) { Text("Stop") }
                }
            }
            OutlinedButton(onClick = { editing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                Text("Change tracking hours")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackingHoursDialog(
    initial: TrackingSchedule,
    onCancel: () -> Unit,
    onSave: (TrackingSchedule, (String?) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun pick(current: Int, set: (Int) -> Unit) =
        TimePickerDialog(context, { _, h, m -> set(h * 60 + m); error = null }, current / 60, current % 60, true).show()

    @Composable
    fun option(mode: Mode, title: String, hint: String) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = MinTouch)
                .selectable(draft.mode == mode, role = Role.RadioButton) { draft = draft.copy(mode = mode); error = null },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(draft.mode == mode, onClick = null)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onCancel() },
        title = { Text("Tracking hours") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                option(Mode.ALWAYS, "All day, every day", "Always tracking (the default)")
                option(Mode.HOURS, "Only these hours", "Pick the days and times")
                if (draft.mode == Mode.HOURS) {
                    Row(Modifier.padding(start = 8.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pick(draft.startMin) { draft = draft.copy(startMin = it) } },
                            modifier = Modifier.weight(1f).heightIn(min = MinTouch)) { Text("From ${TrackingSchedule.fmt(draft.startMin)}") }
                        OutlinedButton(onClick = { pick(draft.endMin) { draft = draft.copy(endMin = it) } },
                            modifier = Modifier.weight(1f).heightIn(min = MinTouch)) { Text("To ${TrackingSchedule.fmt(draft.endMin)}") }
                    }
                    FlowRow(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TrackingSchedule.DAY_NAMES.forEachIndexed { i, d ->
                            FilterChip(
                                selected = draft.days and (1 shl i) != 0,
                                onClick = { draft = draft.copy(days = draft.days xor (1 shl i)); error = null },
                                label = { Text(d) }, modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                    Row(Modifier.padding(start = 8.dp)) {
                        TextButton(onClick = { draft = draft.copy(days = TrackingSchedule.ALL_DAYS) }) { Text("All days") }
                        TextButton(onClick = { draft = draft.copy(days = TrackingSchedule.WEEKDAYS) }) { Text("Mon–Fri") }
                        TextButton(onClick = { draft = draft.copy(days = TrackingSchedule.WEEKDAYS or 32) }) { Text("Mon–Sat") }
                    }
                    if (draft.endMin < draft.startMin) Text(
                        "This shift runs past midnight.", style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                option(Mode.MANUAL, "Only when I switch it on", "Use \"Track now\" on the Home screen")
                if (draft.mode != Mode.ALWAYS) {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Border alert outside hours", style = MaterialTheme.typography.bodyLarge)
                            Text("Tell me if a worker crosses the border", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(draft.borderAlerts, { draft = draft.copy(borderAlerts = it) })
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            Button(
                enabled = !saving,
                onClick = {
                    draft.validationError()?.let { error = it; return@Button }
                    saving = true
                    onSave(draft) { err -> saving = false; error = err }
                },
            ) { Text(if (saving) "Saving…" else "Save") }
        },
        dismissButton = { TextButton(onClick = onCancel, enabled = !saving) { Text("Cancel") } },
    )
}
