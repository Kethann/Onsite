package com.onsite.app.ui.worker

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.onsite.app.admin.OnSiteDeviceAdminReceiver
import com.onsite.app.core.AppGraph
import com.onsite.app.core.BatteryGuide
import com.onsite.app.core.DeviceStatus
import com.onsite.app.notifications.Notifications
import com.onsite.app.update.UpdateChecker
import com.onsite.app.tracking.LocationProvider
import com.onsite.app.ui.common.BatteryGuideCard
import com.onsite.app.ui.common.StepScreen

private enum class Step { CONSENT, PAIRING, LOCATION, BACKGROUND, NOTIFICATIONS, BATTERY, UPDATES, ADMIN, PIN, SMS, DONE }

/**
 * Worker setup. The current step is derived from real device state every time
 * the screen resumes, so leaving to system Settings and coming back (or
 * revoking something later) always lands on the right step.
 */
@Composable
fun WorkerSetupFlow(vm: WorkerViewModel, onFinished: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = AppGraph.prefs
    val loc = remember { LocationProvider(context) }
    var refresh by remember { mutableIntStateOf(0) }
    var notificationsAsked by rememberSaveable { mutableStateOf(false) }
    var backgroundDenied by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }

    // Subscribe (not just read .value) so a prefs write — e.g. accepting consent — recomposes this screen.
    val prefsVersion by prefs.changes.collectAsState()
    val step = remember(refresh, prefsVersion) {
        when {
            prefs.consentAcceptedAt == 0L -> Step.CONSENT
            !prefs.isPaired -> Step.PAIRING
            !loc.hasForegroundPermission() -> Step.LOCATION
            !loc.hasBackgroundPermission() -> Step.BACKGROUND
            Build.VERSION.SDK_INT >= 33 && !Notifications.canPost(context) && !notificationsAsked -> Step.NOTIFICATIONS
            !DeviceStatus.isIgnoringBatteryOptimizations(context) && !prefs.batteryExplainerSeen -> Step.BATTERY
            !UpdateChecker.canInstall(context) -> Step.UPDATES
            !OnSiteDeviceAdminReceiver.isActive(context) -> Step.ADMIN
            !prefs.hasPin -> Step.PIN
            !prefs.smsStepDone -> Step.SMS
            else -> Step.DONE
        }
    }
    val total = 9
    fun label(n: Int) = "Step $n of $total"

    val fgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        backgroundDenied = !granted
        refresh++
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsAsked = true; refresh++
    }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        prefs.batteryExplainerSeen = true; refresh++
    }
    val adminLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    val updatesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        prefs.smsStepDone = true; refresh++
    }
    val appSettings = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }

    when (step) {
        Step.CONSENT -> ConsentScreen(onAccept = { prefs.consentAcceptedAt = System.currentTimeMillis() }, onBack = onBack)

        Step.PAIRING -> PairingScreen(vm, step = label(1), onPaired = { refresh++ })

        Step.LOCATION -> StepScreen(
            icon = Icons.Filled.MyLocation, step = label(2),
            title = "Allow location",
            body = "OnSite needs your location to confirm you're at your work site.\n\n" +
                "On the next screen, choose \"While using the app\". We'll ask about background access separately.",
            primaryLabel = "Continue",
            onPrimary = {
                fgLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            secondaryLabel = "Open app settings", onSecondary = appSettings,
        )

        Step.BACKGROUND -> StepScreen(
            icon = Icons.Filled.LocationOn, step = label(3),
            title = "Allow location all the time",
            body = "So tracking keeps working when the phone is in your pocket, OnSite needs \"Allow all the time\".\n\n" +
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    "Android will open a settings page. Tap Location → \"Allow all the time\", then come back."
                else "In the next pop-up, choose \"Allow all the time\".") +
                "\n\nLocation is recorded for as long as this phone is linked to OnSite.",
            primaryLabel = if (backgroundDenied) "Open settings" else "Continue",
            onPrimary = {
                if (backgroundDenied) appSettings()
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            },
        )

        Step.NOTIFICATIONS -> StepScreen(
            icon = Icons.Filled.Notifications, step = label(4),
            title = "Show status notification",
            body = "Android requires a small, silent notification while OnSite runs. It just says \"OnSite is active.\" — no sounds, no pop-ups.",
            primaryLabel = "Continue",
            onPrimary = { if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
            secondaryLabel = "Skip", onSecondary = { notificationsAsked = true; refresh++ },
        )

        Step.BATTERY -> StepScreen(
            icon = Icons.Filled.BatteryChargingFull, step = label(5),
            title = "Let OnSite run in the background",
            body = "Your phone may pause apps to save battery, which would stop OnSite from checking in.\n\n" +
                "Next, Android will ask \"Let app always run in background?\". Please tap Allow.\n\n" +
                "OnSite checks your location only every 10 minutes, so battery use stays low.",
            primaryLabel = "Continue",
            onPrimary = { batteryLauncher.launch(BatteryGuide.requestIgnoreOptimizationsIntent(context)) },
            extra = { if (BatteryGuide.detect() != BatteryGuide.Vendor.STOCK) BatteryGuideCard(allowVendorPicker = false) },
        )

        Step.UPDATES -> StepScreen(
            icon = Icons.Filled.SystemUpdate, step = label(6),
            title = "Allow automatic updates",
            body = "OnSite keeps itself up to date so you always have the latest safety fixes, with no action from you. " +
                "On the next screen, turn ON \"Allow from this source\" for OnSite, then come back.\n\n" +
                "After this one-time step, updates install quietly in the background — no pop-ups, no taps.",
            primaryLabel = if (UpdateChecker.canInstall(context)) "Continue" else "Allow updates",
            onPrimary = {
                if (UpdateChecker.canInstall(context)) refresh++
                else updatesLauncher.launch(UpdateChecker.installPermissionIntent(context))
            },
        )

        Step.ADMIN -> StepScreen(
            icon = Icons.Filled.AdminPanelSettings, step = label(7),
            title = "Turn on device protection",
            body = "This stops OnSite from being uninstalled by accident during your shift. " +
                "Your supervisor's PIN is needed to turn it off.\n\nOnSite can't read your messages, photos or other apps.",
            primaryLabel = "Turn on",
            onPrimary = { adminLauncher.launch(OnSiteDeviceAdminReceiver.enableIntent(context)) },
        )

        Step.PIN -> SetPinScreen(step = label(8), onSet = { prefs.setPin(it); refresh++ })

        Step.SMS -> StepScreen(
            icon = Icons.Filled.Sms, step = label(9),
            title = "Emergency text alerts (optional)",
            body = "If your phone has signal but no mobile data, OnSite can send your supervisor a text for a few critical " +
                "events only: leaving the site area, the phone switching off, or location being turned off.\n\n" +
                "Standard SMS charges may apply.",
            primaryLabel = "Allow text alerts",
            onPrimary = { smsLauncher.launch(Manifest.permission.SEND_SMS) },
            secondaryLabel = "Not now", onSecondary = { prefs.smsStepDone = true; refresh++ },
        )

        Step.DONE -> LaunchedEffect(Unit) {
            vm.completeSetup()
            onFinished()
        }
    }
}

@Composable
fun ConsentScreen(onAccept: () -> Unit, onBack: () -> Unit) {
    StepScreen(
        icon = Icons.Filled.PrivacyTip,
        title = "Before you start",
        body = "This phone will share its location with your employer for as long as it is linked to OnSite.",
        primaryLabel = "I understand and agree",
        onPrimary = onAccept,
        secondaryLabel = "Back", onSecondary = onBack,
        extra = {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    listOf(
                        "What is shared: your location about every 10 minutes, battery level, and whether location is turned on.",
                        "When: all the time while this phone is linked — day and night, until your supervisor unlinks it.",
                        "Why: to confirm attendance and safety on the work site.",
                        "Who sees it: your employer's supervisors only.",
                        "Alerts: your supervisor is told if you leave the site area, the phone is switched off, or location is turned off.",
                        "Stopping: ask your supervisor to unlink this phone.",
                    ).forEach {
                        Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        },
    )
}
