package com.onsite.app.ui.owner

import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.remote.PairingCodes
import com.onsite.app.ui.common.EmptyState
import com.onsite.app.ui.common.LoadingState
import com.onsite.app.ui.common.MinTouch
import com.onsite.app.ui.common.StatusDot
import com.onsite.app.ui.common.relativeTime

@Composable
fun WorkersScreen(vm: OwnerViewModel, startAdding: Boolean, onOpen: (String) -> Unit, onCreateSite: () -> Unit) {
    val statuses by vm.statuses.collectAsState()
    val sites by vm.sites.collectAsState()
    var adding by rememberSaveable { mutableStateOf(startAdding) }

    Box(Modifier.fillMaxSize()) {
        val list = statuses
        when {
            list == null -> LoadingState()
            list.isEmpty() -> EmptyState(Icons.Filled.PersonAdd, "No workers yet",
                "Add a worker, then scan their pairing QR code with the OnSite app on their phone.", "+ Add Worker") { adding = true }
            else -> LazyColumn(contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list.sortedBy { it.worker.name.lowercase() }, key = { it.worker.id }) { s ->
                    val w = s.worker
                    Card(Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable { onOpen(w.id) }) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(s.dot.color(), s.reason)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(w.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (w.deviceUid == null) "Not paired · code ${w.pairingCode ?: "—"}"
                                    else "Connected · last seen ${relativeTime(w.lastUpdate).lowercase()}",
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(s.site?.name ?: "No site", style = MaterialTheme.typography.bodySmall)
                            }
                            w.lastBattery?.let { Text("$it%", style = MaterialTheme.typography.labelLarge) }
                        }
                    }
                }
            }
        }
        if (!list.isNullOrEmpty()) ExtendedFloatingActionButton(
            onClick = { adding = true }, icon = { Icon(Icons.Filled.PersonAdd, null) }, text = { Text("Add worker") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    if (adding) {
        WorkerFormDialog(
            title = "Add worker", sites = sites, onCreateSite = { adding = false; onCreateSite() },
            onDismiss = { adding = false },
            onSave = { name, phone, siteId -> vm.addWorker(name, phone, siteId) { adding = false; onOpen(it.id) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkerFormDialog(
    title: String,
    sites: List<SiteEntity>,
    initialName: String = "",
    initialPhone: String = "",
    initialSiteId: String? = sites.firstOrNull()?.id,
    onCreateSite: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (String, String, String?) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var phone by remember { mutableStateOf(initialPhone) }
    var siteId by remember { mutableStateOf(initialSiteId) }
    var expanded by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(phone, { phone = it.take(20) }, label = { Text("Phone (optional)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                if (sites.isEmpty()) {
                    Text("No sites yet — you can assign one later.", style = MaterialTheme.typography.bodySmall)
                    onCreateSite?.let { TextButton(onClick = it) { Text("Create a site first") } }
                } else {
                    ExposedDropdownMenuBox(expanded, { expanded = it }) {
                        OutlinedTextField(
                            value = sites.firstOrNull { it.id == siteId }?.name ?: "No site", onValueChange = {}, readOnly = true,
                            label = { Text("Site") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(expanded, { expanded = false }) {
                            DropdownMenuItem(text = { Text("No site") }, onClick = { siteId = null; expanded = false })
                            sites.forEach { s -> DropdownMenuItem(text = { Text(s.name) }, onClick = { siteId = s.id; expanded = false }) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name, phone, siteId) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

fun qrBitmap(content: String, size: Int = 640): Bitmap {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i -> if (matrix.get(i % size, i / size)) AColor.BLACK else AColor.WHITE }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
fun WorkerDetailScreen(vm: OwnerViewModel, workerId: String, onRemoved: () -> Unit) {
    val statuses by vm.statuses.collectAsState()
    val sites by vm.sites.collectAsState()
    val s = statuses?.firstOrNull { it.worker.id == workerId } ?: run { LoadingState(); return }
    val w = s.worker
    var editing by remember { mutableStateOf(false) }
    var confirmRegen by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(s.dot.color(), s.reason, size = 16)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(w.name, style = MaterialTheme.typography.headlineSmall)
                Text(s.reason, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Site: ${s.site?.name ?: "None"}")
                Text("Phone: ${w.phone.ifBlank { "—" }}")
                Text("Device: ${if (w.deviceUid != null) "Connected" else "Not paired"}")
                Text("Battery: ${w.lastBattery?.let { "$it%" + if (w.lastCharging == true) " (charging)" else "" } ?: "—"}")
                Text("Location services: ${when (w.gpsEnabled) { true -> "On"; false -> "OFF"; null -> "—" }}")
                Text("Last update: ${relativeTime(w.lastUpdate)}")
                w.intervalMin?.let { Text("Reporting every $it min") }
            }
        }
        Spacer(Modifier.height(16.dp))

        if (w.deviceUid != null) {
            val latest by vm.latestVersion.collectAsState()
            val outdated = latest != null && w.appVersion != null && w.appVersion < latest!!
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("App version", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            w.appVersion == null -> "Not reported yet"
                            outdated -> "Update pending: this phone has not updated yet."
                            else -> "Up to date"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (outdated) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (outdated) OutlinedButton(
                        onClick = { vm.askToUpdate(w) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
                    ) { Text("Ask to update (pop-up when they open OnSite)") }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        if (w.deviceUid != null) {
            var pin by remember(w.id) { mutableStateOf<String?>(null) }
            var loaded by remember(w.id) { mutableStateOf(false) }
            var show by remember(w.id) { mutableStateOf(false) }
            LaunchedEffect(w.id) { pin = vm.loadWorkerPin(w.id); loaded = true }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Supervisor PIN", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            !loaded -> "Loading…"
                            pin == null -> "Not set yet. It appears here once the PIN is saved on the worker's phone."
                            show -> pin!!
                            else -> "•".repeat(pin!!.length)
                        },
                        style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace,
                    )
                    if (pin != null) TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show PIN") }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        if (w.pairingCode != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (w.deviceUid == null) "Scan to pair" else "Pairing code (already used)", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(12.dp))
                    if (w.deviceUid == null) {
                        val bmp = remember(w.pairingCode) { qrBitmap(PairingCodes.qrPayload(w.pairingCode)).asImageBitmap() }
                        Image(
                            bmp, "Pairing QR code for ${w.name}", filterQuality = FilterQuality.None,
                            modifier = Modifier.size(240.dp).background(Color.White, RoundedCornerShape(8.dp)).padding(8.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    Text(w.pairingCode, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
                    Text("Manual entry: open OnSite on the worker's phone → Enter code.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        OutlinedButton(onClick = { editing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) { Text("Edit details / change site") }
        Spacer(Modifier.height(8.dp))
        if (w.deviceUid != null) {
            OutlinedButton(onClick = { confirmLogout = true }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) { Text("Log out worker's phone") }
            Spacer(Modifier.height(8.dp))
        }
        OutlinedButton(onClick = { confirmRegen = true }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
            Text(if (w.deviceUid == null) "Generate new code" else "Re-pair on a new phone")
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { confirmRemove = true },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
        ) { Text("Remove worker") }
    }

    if (editing) WorkerFormDialog(
        title = "Edit worker", sites = sites, initialName = w.name, initialPhone = w.phone, initialSiteId = w.siteId,
        onDismiss = { editing = false },
        onSave = { n, p, sid -> vm.updateWorker(w, n, p, sid); editing = false },
    )
    if (confirmLogout) OwnerActionGate(
        title = "Log out ${w.name}?",
        text = "Their phone stops tracking and returns to the start screen. The worker stays in your list and can sign in again with the same code.",
        confirmLabel = "Log out",
        onConfirmed = { confirmLogout = false; vm.logoutWorker(w) },
        onDismiss = { confirmLogout = false },
    )
    if (confirmRegen) OwnerActionGate(
        title = "Issue a new pairing code?",
        text = "The current phone (if any) stops reporting immediately. Use this when a worker changes phones.",
        confirmLabel = "New code",
        onConfirmed = { vm.regenerateCode(w); confirmRegen = false },
        onDismiss = { confirmRegen = false },
    )
    if (confirmRemove) OwnerActionGate(
        title = "Remove ${w.name}?",
        text = "This deletes the worker and their location history. Their phone will stop reporting.",
        confirmLabel = "Remove",
        onConfirmed = { confirmRemove = false; vm.removeWorker(w, onRemoved) },
        onDismiss = { confirmRemove = false },
    )
}
