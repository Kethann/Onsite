package com.onsite.app.ui.worker

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.onsite.app.core.AppGraph
import com.onsite.app.core.AppPermission
import com.onsite.app.core.PermissionHub
import com.onsite.app.ui.common.PermissionChecklist
import com.onsite.app.ui.common.rememberPermissionState
import com.onsite.app.tracking.LocationProvider
import com.onsite.app.tracking.TrackingService
import com.onsite.app.ui.common.MinTouch

/**
 * The only screen a worker normally sees. Deliberately minimal: no map, no
 * history, no settings, no stop button. A long-press on the logo opens the
 * PIN-gated supervisor screen.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackingStatusScreen(vm: WorkerViewModel, onSupervisorAccess: () -> Unit) {
    val context = LocalContext.current
    val prefs = AppGraph.prefs
    val site by vm.site.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    var showSignOut by remember { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        tick++
        if (!prefs.unpairedRemotely) TrackingService.start(context)
        onPauseOrDispose { }
    }

    val unpaired = prefs.unpairedRemotely
    val perms = rememberPermissionState(PermissionHub.workerRunning)

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(96.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                .combinedClickable(onClick = {}, onLongClick = onSupervisorAccess)
                .semantics { contentDescription = "OnSite" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.LocationOn, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(24.dp))

        if (unpaired) {
            Text("This phone is no longer linked", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text("Tracking has stopped. Please speak to your supervisor.", textAlign = TextAlign.Center)
            return@Column
        }

        val locationOff = perms.items.any { it.perm == AppPermission.GPS && !it.granted }
        Text(
            if (locationOff) "Location is switched off" else if (perms.requiredMissing) "Tracking needs attention" else "Tracking active",
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        if (locationOff) {
            Spacer(Modifier.height(8.dp))
            Text("Turn on location to resume check-ins.", textAlign = TextAlign.Center)
            Button(onClick = { perms.fix(AppPermission.GPS) }, enabled = !perms.running) {
                Text("Turn on location")
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                Text("Site: ${site?.name ?: "Not assigned yet"}", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Last check-in: ${com.onsite.app.ui.common.relativeTime(prefs.lastSampleAt.takeIf { it > 0 }).lowercase()}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!perms.allGranted) {
            Spacer(Modifier.height(24.dp))
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (perms.requiredMissing) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.secondaryContainer,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Icon(Icons.Filled.Warning, null)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        (if (perms.requiredMissing) "Tracking may stop. Please allow: " else "Recommended: ") +
                            perms.missing.joinToString { it.title } + ".",
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = perms.fixAll, enabled = !perms.running, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                        Text("Fix everything")
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            PermissionChecklist(perms, showVendorGuide = false)
        }
    }

    Text(
        "OnSite ${com.onsite.app.BuildConfig.VERSION_NAME}",
        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    // Visible exit for supervisors only: nothing happens without the PIN.
    TextButton(
        onClick = { showSignOut = true },
        modifier = Modifier.align(Alignment.TopStart).padding(8.dp).heightIn(min = MinTouch),
    ) {
        Icon(Icons.AutoMirrored.Filled.Logout, null, Modifier.size(20.dp))
        Spacer(Modifier.size(8.dp))
        Text("Sign out")
    }
    }

    if (showSignOut) {
        SupervisorSignOutDialog(vm, onDismiss = { showSignOut = false }, onSignedOut = { showSignOut = false })
    }
}

