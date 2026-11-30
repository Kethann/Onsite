package com.onsite.app.ui.owner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.onsite.app.BuildConfig
import com.onsite.app.ui.UpdateController
import com.onsite.app.core.PermissionHub
import com.onsite.app.ui.common.PermissionChecklist
import com.onsite.app.ui.common.rememberPermissionState
import com.onsite.app.ui.common.MinTouch
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(vm: OwnerViewModel, onSignedOut: () -> Unit) {
    val scope = rememberCoroutineScope()
    var sms by remember { mutableStateOf("") }
    var offline by remember { mutableFloatStateOf(30f) }
    var updateMsg by remember { mutableStateOf<String?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out of this phone?") },
            text = { Text("You'll sign in again with your email and password.") },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; vm.signOut(onSignedOut) }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }

    LaunchedEffect(Unit) {
        val cfg = vm.loadConfig()
        sms = cfg.smsNumber
        offline = cfg.offlineThresholdMin.toFloat()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Account", style = MaterialTheme.typography.titleMedium)
                Text(vm.email ?: "Signed in", style = MaterialTheme.typography.bodyMedium)
                if (vm.isDemo) Text("Demo mode — data stays on this phone.", style = MaterialTheme.typography.bodySmall)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("SMS & offline", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    sms, { sms = it.take(20) }, label = { Text("SMS fallback number") },
                    supportingText = { Text("Texted here when a worker has signal but no data.") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text("Mark offline after ${offline.roundToInt()} min without an update", style = MaterialTheme.typography.bodyMedium)
                Slider(offline, { offline = (it / 5).roundToInt() * 5f }, valueRange = 15f..120f)
                Button(onClick = { vm.saveConfig(sms, offline.roundToInt()) }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                    Text("Save")
                }
            }
        }
        AlertPopupSettings(vm)
        ActionPinCard()
        PermissionChecklist(rememberPermissionState(PermissionHub.owner))
        TestAlertCard()
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("App", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyMedium)
                updateMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { scope.launch { updateMsg = if (UpdateController.checkNow()) "Update found." else "You're on the latest version." } },
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
                ) { Text("Check for updates") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { if (vm.isDemo) vm.signOut(onSignedOut) else confirmSignOut = true }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                    Text(if (vm.isDemo) "Exit demo" else "Sign out")
                }
            }
        }
    }
}

/** Sends a sample critical alert to this phone, so the owner can check notifications really arrive. */
@Composable
private fun TestAlertCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var result by remember { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Test notifications", style = MaterialTheme.typography.titleMedium)
            Text(
                "Sends a sample alert to this phone. If you don't see it, allow Notifications above and set battery to Unrestricted.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            OutlinedButton(
                onClick = {
                    if (!com.onsite.app.notifications.Notifications.canPost(context)) {
                        result = "Notifications are blocked for OnSite. Allow them above first."
                    } else {
                        val a = com.onsite.app.data.local.AlertEventEntity(
                            id = "test-" + java.util.UUID.randomUUID(), ownerId = "", workerId = null, workerName = "Test worker", siteId = null,
                            type = com.onsite.app.data.local.AlertType.ZONE_EXIT,
                            severity = com.onsite.app.data.local.AlertType.ZONE_EXIT.severity,
                            message = "Test worker: this is a test alert. Real alerts look like this.",
                            createdAt = System.currentTimeMillis(),
                        )
                        com.onsite.app.notifications.Notifications.showOwnerAlert(context, a)
                        result = "Test alert sent. Check your notifications."
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
            ) { Text("Send test alert") }
        }
    }
}
