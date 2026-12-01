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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import com.onsite.app.data.local.trackingSetting
import com.onsite.app.schedule.TrackingSchedule
import com.onsite.app.schedule.TrackingSchedule.Mode
import com.onsite.app.schedule.WorkerTracking
import com.onsite.app.ui.common.StatusDot
import com.onsite.app.ui.common.MinTouch

/**
 * The one place the owner decides WHEN workers' phones track. Shown on Home and in Settings.
 * Default is "All day, every day"; everything else is optional and can be changed back at any time.
 */
@Composable
fun TrackingHoursCard(vm: OwnerViewModel, modifier: Modifier = Modifier) {
    val schedule by vm.schedule.collectAsState()
    val workers by vm.workers.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var perWorker by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val on = schedule.isActive(now)

    if (perWorker) WorkerTrackingDialog(vm, onClose = { perWorker = false })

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
            val all = workers.orEmpty()
            if (all.isNotEmpty()) {
                val off = all.count { it.trackingSetting == WorkerTracking.OFF }
                val always = all.count { it.trackingSetting == WorkerTracking.ON }
                if (off + always > 0) Text(
                    listOfNotNull(
                        off.takeIf { it > 0 }?.let { "$it switched off" },
                        always.takeIf { it > 0 }?.let { "$it always on" },
                    ).joinToString(" · ") + " (their own setting)",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = { perWorker = true }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                    Text("Turn tracking on/off per worker")
                }
            }
        }
    }
}

/** A tappable checkbox with its label (the whole row is the touch target). */
@Composable
private fun CheckRow(label: String, checked: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    Row(
        modifier.heightIn(min = MinTouch).toggleable(checked, role = Role.Checkbox) { onToggle() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The owner's three-way switch for one worker: by hours / always / off. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkerTrackingSelector(setting: WorkerTracking, modifier: Modifier = Modifier, onChange: (WorkerTracking) -> Unit) {
    val options = WorkerTracking.entries
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { i, o ->
            SegmentedButton(
                selected = setting == o,
                onClick = { if (setting != o) onChange(o) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                icon = {},
            ) { Text(o.label, maxLines = 1) }
        }
    }
}

/** What one worker's tracking is doing right now, in plain words. */
fun trackingNowText(setting: WorkerTracking, schedule: TrackingSchedule, now: Long): String = when (setting) {
    WorkerTracking.OFF -> "Off: not tracked, no border alerts"
    WorkerTracking.ON -> "Always on: tracked all the time"
    WorkerTracking.AUTO -> if (schedule.isActive(now)) "Tracking now (your tracking hours)"
                           else "Not tracking now (outside your tracking hours)"
}

/** Every worker with their own tracking switch, plus "all workers" shortcuts. Opened from Home, Settings and the Map. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkerTrackingDialog(vm: OwnerViewModel, onClose: () -> Unit) {
    val workers by vm.workers.collectAsState()
    val statuses by vm.statuses.collectAsState()
    val schedule by vm.schedule.collectAsState()
    val now = System.currentTimeMillis()
    val list = workers.orEmpty()
    val dots = statuses.orEmpty().associate { it.worker.id to it }
    var confirmAllOff by remember { mutableStateOf(false) }

    if (confirmAllOff) AlertDialog(
        onDismissRequest = { confirmAllOff = false },
        title = { Text("Switch off tracking for everyone?") },
        text = { Text("No locations and no border alerts for any worker until you switch them back on. \"Locate now\" still works.") },
        confirmButton = {
            Button(onClick = { vm.setWorkerTracking(list.map { it.id }, WorkerTracking.OFF); confirmAllOff = false }) { Text("Switch all off") }
        },
        dismissButton = { TextButton(onClick = { confirmAllOff = false }) { Text("Cancel") } },
    )

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Tracking per worker") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Your tracking hours: ${schedule.summary(now)}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (list.isEmpty()) Text("No workers yet. Add them in the Workers tab.")
                list.forEach { w ->
                    val setting = w.trackingSetting
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            dots[w.id]?.let { StatusDot(it.dot.color(), it.reason, size = 10); Spacer(Modifier.width(8.dp)) }
                            Text(w.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (w.deviceUid == null) Text(
                                "not paired", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        WorkerTrackingSelector(setting) { vm.setWorkerTracking(listOf(w.id), it) }
                        Text(
                            trackingNowText(setting, schedule, now), style = MaterialTheme.typography.bodySmall,
                            color = if (setting == WorkerTracking.OFF) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (list.size > 1) {
                    HorizontalDivider()
                    Text("All workers", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.setWorkerTracking(list.map { it.id }, WorkerTracking.AUTO) }) { Text("All by hours") }
                        OutlinedButton(onClick = { vm.setWorkerTracking(list.map { it.id }, WorkerTracking.ON) }) { Text("All always") }
                        OutlinedButton(onClick = { confirmAllOff = true }) { Text("All off") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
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
                    // "Every day" ticks all seven; or tick particular days.
                    val everyDay = draft.days == TrackingSchedule.ALL_DAYS
                    CheckRow("Every day", everyDay, Modifier.padding(start = 8.dp)) {
                        draft = draft.copy(days = if (everyDay) 0 else TrackingSchedule.ALL_DAYS); error = null
                    }
                    FlowRow(Modifier.padding(start = 8.dp)) {
                        TrackingSchedule.DAY_NAMES.forEachIndexed { i, d ->
                            CheckRow(d, draft.days and (1 shl i) != 0, Modifier.width(88.dp)) {
                                draft = draft.copy(days = draft.days xor (1 shl i)); error = null
                            }
                        }
                    }
                    Row(Modifier.padding(start = 8.dp)) {
                        TextButton(onClick = { draft = draft.copy(days = TrackingSchedule.WEEKDAYS); error = null }) { Text("Mon–Fri") }
                        TextButton(onClick = { draft = draft.copy(days = TrackingSchedule.WEEKDAYS or 32); error = null }) { Text("Mon–Sat") }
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
