package com.onsite.app.ui.worker

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.onsite.app.core.AppGraph
import com.onsite.app.core.PermissionHub
import com.onsite.app.ui.common.PermissionChecklist
import com.onsite.app.ui.common.rememberPermissionState
import com.onsite.app.ui.common.StepScreen

private enum class Step { CONSENT, PAIRING, PERMISSIONS, PIN, DONE }

/**
 * Worker setup: consent, pair, then ONE permissions screen (everything at once
 * with an "Allow everything" button), then the supervisor PIN. The current step
 * is derived from real device state every time the screen resumes, so leaving
 * to system Settings and coming back always lands on the right step.
 */
@Composable
fun WorkerSetupFlow(vm: WorkerViewModel, onFinished: () -> Unit, onBack: () -> Unit) {
    val prefs = AppGraph.prefs
    val perms = rememberPermissionState(PermissionHub.worker)

    // Subscribe (not just read .value) so a prefs write — e.g. accepting consent — recomposes this screen.
    val prefsVersion by prefs.changes.collectAsState()
    val step = remember(perms.items, prefsVersion) {
        when {
            prefs.consentAcceptedAt == 0L -> Step.CONSENT
            // First page: check everything and allow it in one go. Skipped when everything is already allowed.
            !perms.requiredGranted || (!perms.allGranted && !prefs.permissionsPageSeen) -> Step.PERMISSIONS
            !prefs.isPaired -> Step.PAIRING
            !prefs.hasPin -> Step.PIN
            else -> Step.DONE
        }
    }
    val total = 3
    fun label(n: Int) = "Step $n of $total"

    when (step) {
        Step.CONSENT -> ConsentScreen(onAccept = { prefs.consentAcceptedAt = System.currentTimeMillis() }, onBack = onBack)

        Step.PAIRING -> PairingScreen(vm, step = label(2), onPaired = { })

        Step.PERMISSIONS -> StepScreen(
            icon = Icons.Filled.AdminPanelSettings, step = label(1),
            title = "Allow what OnSite needs",
            body = "Tap \"Allow everything\" and follow the pop-ups. When asked about location, choose \"Allow all the time\". " +
                "On the settings pages, turn the switch ON for OnSite, then come back.\n\n" +
                "Location is recorded about every 10 minutes for as long as this phone is linked to OnSite, " +
                "so battery use stays low.",
            primaryLabel = if (perms.running) "Working… follow the pop-ups" else "Allow everything",
            onPrimary = { if (!perms.running) perms.fixAll() },
            // Everything that is required is allowed; the rest is optional, so it can be skipped.
            secondaryLabel = if (perms.requiredGranted) "Continue without the rest" else null,
            onSecondary = { prefs.permissionsPageSeen = true },
            extra = { PermissionChecklist(perms) },
        )

        Step.PIN -> {
            val saving by vm.pinSaving.collectAsState()
            val pinError by vm.pinError.collectAsState()
            SetPinScreen(step = label(3), saving = saving, serverError = pinError, onSet = { vm.savePin(it) })
        }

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
