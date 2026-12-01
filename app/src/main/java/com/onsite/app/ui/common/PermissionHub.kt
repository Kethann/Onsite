package com.onsite.app.ui.common

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.core.content.ContextCompat
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import com.onsite.app.admin.OnSiteDeviceAdminReceiver
import com.onsite.app.core.AppPermission
import com.onsite.app.core.BatteryGuide
import com.onsite.app.core.PermissionHub
import com.onsite.app.update.UpdateChecker
import kotlinx.coroutines.delay

data class PermissionItem(val perm: AppPermission, val granted: Boolean)

/** Live permission state plus the actions that fix it. Create with [rememberPermissionState]. */
class PermissionState internal constructor(
    val items: List<PermissionItem>,
    val running: Boolean,
    /** One tap: walks through everything that's missing, opening each system screen in turn. */
    val fixAll: () -> Unit,
    /** Fix a single item (system pop-up where one exists, otherwise the exact Settings page). */
    val fix: (AppPermission) -> Unit,
    val openAppSettings: () -> Unit,
    /** Jump straight to the system Settings page for this item (works whether or not it's allowed). */
    val openPage: (AppPermission) -> Unit,
) {
    val missing: List<AppPermission> get() = items.filter { !it.granted }.map { it.perm }
    val allGranted: Boolean get() = items.all { it.granted }
    val requiredGranted: Boolean get() = items.all { it.granted || !it.perm.required }
    val requiredMissing: Boolean get() = !requiredGranted
}

/**
 * Re-checks every permission each time the screen resumes or a system dialog
 * returns, so state is always real. [PermissionState.fixAll] keeps going by
 * itself after each screen the user comes back from; anything the user
 * declines is skipped (not nagged) and stays visible as a row to tap.
 */
@Composable
fun rememberPermissionState(perms: List<AppPermission>): PermissionState {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    // Saved as comma-joined names so they survive rotation / process death.
    var askedCsv by rememberSaveable { mutableStateOf("") }   // runtime prompts already shown once
    var triedCsv by rememberSaveable { mutableStateOf("") }   // attempted during the current fixAll run
    var running by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { tick++ }
        }
        ContextCompat.registerReceiver(
            context, receiver,
            IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION).apply {
                addAction(LocationManager.MODE_CHANGED_ACTION)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    val batch = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val single = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { tick++ }
    val gpsDialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { tick++ }

    val applicable = remember(perms) { perms.filter { PermissionHub.isApplicable(context, it) } }
    val items = remember(tick, applicable) { applicable.map { PermissionItem(it, PermissionHub.isGranted(context, it)) } }

    fun asked(p: AppPermission) = p.name in askedCsv.split(',')
    fun markAsked(vararg ps: AppPermission) { askedCsv = (askedCsv.split(',') + ps.map { it.name }).filter { it.isNotEmpty() }.distinct().joinToString(",") }
    fun markTried(vararg ps: AppPermission) { triedCsv = (triedCsv.split(',') + ps.map { it.name }).filter { it.isNotEmpty() }.distinct().joinToString(",") }
    fun granted(p: AppPermission) = PermissionHub.isGranted(context, p)

    fun openScreen(intent: Intent) {
        val ok = runCatching { screen.launch(intent) }.isSuccess
        if (!ok) runCatching { screen.launch(appDetailsIntent(context)) }
    }

    /** Runtime prompts the system can show together: location, notifications, SMS. */
    fun requestBasics(wanted: List<AppPermission>) {
        val todo = wanted.filter { it in applicable && !granted(it) }
        if (todo.isEmpty()) return
        // Notifications blocked although the permission itself is granted (app or channel switched off): settings page.
        val notifPermOk = Build.VERSION.SDK_INT < 33 ||
            androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (AppPermission.NOTIFICATIONS in todo && notifPermOk) {
            openScreen(notificationSettingsIntent(context))
            if (todo.size == 1) return
        }
        val fresh = todo.filter { !asked(it) && !(it == AppPermission.NOTIFICATIONS && notifPermOk) }
        if (fresh.isEmpty() && todo.all { it == AppPermission.NOTIFICATIONS && notifPermOk }) return
        // Android only shows a prompt twice; after that the only route is the app's Settings page.
        if (fresh.isEmpty()) {
            if (todo.any { it == AppPermission.NOTIFICATIONS } && todo.size == 1) openScreen(notificationSettingsIntent(context))
            else openScreen(appDetailsIntent(context))
            return
        }
        val names = buildList {
            if (AppPermission.LOCATION in fresh) { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION) }
            if (AppPermission.NOTIFICATIONS in fresh) {
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS) else openScreen(notificationSettingsIntent(context))
            }
            if (AppPermission.SMS in fresh) add(Manifest.permission.SEND_SMS)
            if (AppPermission.RECEIVE_SMS in fresh) add(Manifest.permission.RECEIVE_SMS)
            if (AppPermission.CAMERA in fresh) add(Manifest.permission.CAMERA)
        }
        markAsked(*fresh.toTypedArray())
        if (names.isNotEmpty()) batch.launch(names.toTypedArray())
    }

    fun fix(p: AppPermission) {
        when (p) {
            AppPermission.LOCATION, AppPermission.NOTIFICATIONS, AppPermission.SMS, AppPermission.RECEIVE_SMS, AppPermission.CAMERA -> requestBasics(listOf(p))
            AppPermission.BACKGROUND_LOCATION -> when {
                !granted(AppPermission.LOCATION) -> requestBasics(listOf(AppPermission.LOCATION))
                asked(p) || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> openScreen(appDetailsIntent(context))
                else -> { markAsked(p); single.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
            }
            AppPermission.GPS -> {
                // Google's "Turn on location?" pop-up: one tap, no trip to Settings.
                val req = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 10 * 60_000L).build()
                val settings = LocationSettingsRequest.Builder().addLocationRequest(req).setAlwaysShow(true).build()
                runCatching {
                    LocationServices.getSettingsClient(context).checkLocationSettings(settings)
                        .addOnSuccessListener { tick++ }
                        .addOnFailureListener { e ->
                            val ok = (e as? ResolvableApiException)?.let {
                                runCatching { gpsDialog.launch(IntentSenderRequest.Builder(it.resolution).build()) }.isSuccess
                            } == true
                            if (!ok) openScreen(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        }
                }.onFailure { openScreen(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            }
            AppPermission.BATTERY -> openScreen(BatteryGuide.requestIgnoreOptimizationsIntent(context))
            AppPermission.UPDATES -> openScreen(UpdateChecker.installPermissionIntent(context))
            AppPermission.ADMIN -> openScreen(OnSiteDeviceAdminReceiver.enableIntent(context))
        }
    }

    // fixAll driver: after each dialog/screen returns (tick changes), do the next missing item.
    LaunchedEffect(tick, running) {
        if (!running) return@LaunchedEffect
        delay(350)
        val tried = triedCsv.split(',')
        val next = items.firstOrNull { !it.granted && it.perm.name !in tried }?.perm
        if (next == null) { running = false; return@LaunchedEffect }
        val basics = setOf(AppPermission.LOCATION, AppPermission.NOTIFICATIONS, AppPermission.SMS, AppPermission.RECEIVE_SMS, AppPermission.CAMERA)
        if (next in basics) {
            // Location + notifications + SMS in one go: the system chains its own pop-ups.
            val group = items.filter { !it.granted && it.perm in basics && it.perm.name !in tried }.map { it.perm }
            markTried(*group.toTypedArray())
            requestBasics(group)
        } else {
            markTried(next)
            fix(next)
        }
    }

    return PermissionState(
        items = items,
        running = running,
        fixAll = { triedCsv = ""; running = true; tick++ },
        fix = ::fix,
        openAppSettings = { openScreen(appDetailsIntent(context)) },
        openPage = { p ->
            openScreen(
                when (p) {
                    AppPermission.LOCATION, AppPermission.BACKGROUND_LOCATION, AppPermission.SMS, AppPermission.RECEIVE_SMS, AppPermission.CAMERA -> appDetailsIntent(context)
                    AppPermission.GPS -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                    AppPermission.NOTIFICATIONS -> notificationSettingsIntent(context)
                    AppPermission.BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    AppPermission.UPDATES -> UpdateChecker.installPermissionIntent(context)
                    AppPermission.ADMIN -> Intent(Settings.ACTION_SECURITY_SETTINGS)
                }
            )
        },
    )
}

private fun appDetailsIntent(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

private fun notificationSettingsIntent(context: Context) =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

private fun AppPermission.icon(): ImageVector = when (this) {
    AppPermission.LOCATION -> Icons.Filled.MyLocation
    AppPermission.BACKGROUND_LOCATION -> Icons.Filled.LocationOn
    AppPermission.GPS -> Icons.Filled.GpsFixed
    AppPermission.NOTIFICATIONS -> Icons.Filled.Notifications
    AppPermission.BATTERY -> Icons.Filled.BatteryChargingFull
    AppPermission.UPDATES -> Icons.Filled.SystemUpdate
    AppPermission.ADMIN -> Icons.Filled.AdminPanelSettings
    AppPermission.SMS, AppPermission.RECEIVE_SMS -> Icons.Filled.Sms
    AppPermission.CAMERA -> Icons.Filled.CameraAlt
}

/**
 * The all-in-one permissions card: progress, one "Allow everything" button,
 * and a row per permission with its own button for fixing just that one.
 */
@Composable
fun PermissionChecklist(state: PermissionState, modifier: Modifier = Modifier, showVendorGuide: Boolean = true) {
    val done = state.items.count { it.granted }
    val total = state.items.size
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Permissions: $done of $total ready", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { if (total == 0) 1f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            if (state.allGranted) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Everything is allowed.", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                Button(
                    onClick = state.fixAll,
                    enabled = !state.running,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) { Text(if (state.running) "Working… follow the pop-ups" else "Allow everything") }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Android will show each pop-up or settings page one after another. Allow it, and you land back here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            state.items.forEach { PermissionRow(it, onFix = { state.fix(it.perm) }, onOpen = { state.openPage(it.perm) }) }
            TextButton(onClick = state.openAppSettings, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                Text("Open all OnSite settings")
            }
            if (showVendorGuide && BatteryGuide.detect() != BatteryGuide.Vendor.STOCK &&
                state.items.any { it.perm == AppPermission.BATTERY }
            ) {
                Spacer(Modifier.height(8.dp))
                BatteryGuideCard(allowVendorPicker = false)
            }
        }
    }
}

@Composable
private fun PermissionRow(item: PermissionItem, onFix: () -> Unit, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (item.granted) Icons.Filled.CheckCircle else item.perm.icon(), null,
            Modifier.size(28.dp),
            tint = if (item.granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(
                item.perm.title + if (item.perm.required) "" else "  (optional)",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(item.perm.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.width(116.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!item.granted) {
                if (item.perm.required) FilledTonalButton(onClick = onFix, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) { Text("Allow") }
                else OutlinedButton(onClick = onFix, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) { Text("Allow") }
            }
            TextButton(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text("Open settings", style = MaterialTheme.typography.labelMedium) }
        }
    }
}
