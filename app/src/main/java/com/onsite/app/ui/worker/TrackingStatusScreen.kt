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
import com.onsite.app.core.ShiftWindow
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
    val loc = remember { LocationProvider(context) }

    LifecycleResumeEffect(Unit) {
        tick++
        if (!prefs.unpairedRemotely) TrackingService.start(context)
        onPauseOrDispose { }
    }

    val unpaired = prefs.unpairedRemotely
    val locationOff = remember(tick) { !loc.isLocationEnabled() }
    val permMissing = remember(tick) { !loc.hasForegroundPermission() || !loc.hasBackgroundPermission() }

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

        Text("Tracking active", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(16.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                Text("Site: ${site?.name ?: "Not assigned yet"}", style = MaterialTheme.typography.titleMedium)
                if (ShiftWindow.ENABLED) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Shift: ${site?.let { ShiftWindow.formatRange(it.shiftStartMin, it.shiftEndMin) } ?: "—"}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }

        if (locationOff || permMissing) {
            Spacer(Modifier.height(24.dp))
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (locationOff) "Location is turned off. Your supervisor has been notified. Please turn it back on."
                        else "Location access must be set to \"Allow all the time\".",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            context.startActivity(
                                if (locationOff) Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                                else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            )
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
                    ) { Text(if (locationOff) "Turn on location" else "Fix permission") }
                }
            }
        }
    }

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

