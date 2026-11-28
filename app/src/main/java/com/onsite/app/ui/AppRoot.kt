package com.onsite.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.onsite.app.core.AppGraph
import com.onsite.app.core.Role
import com.onsite.app.sync.SyncScheduler
import com.onsite.app.ui.common.MinTouch
import com.onsite.app.ui.owner.DemoData
import com.onsite.app.ui.owner.LoginScreen
import com.onsite.app.ui.owner.OwnerHome
import com.onsite.app.ui.worker.AdminUnlockScreen
import com.onsite.app.ui.worker.TrackingStatusScreen
import com.onsite.app.ui.worker.WorkerSetupFlow
import com.onsite.app.ui.worker.WorkerViewModel
import kotlinx.coroutines.launch

/** Top-level router: access code → (owner dashboard) or (worker setup | locked tracking screen). */
@Composable
fun AppRoot(openAlerts: Boolean) {
    val prefs = AppGraph.prefs
    val changes by prefs.changes.collectAsState()
    val scope = rememberCoroutineScope()
    var adminScreen by rememberSaveable { mutableStateOf(false) }
    // Which path the person picked on the first screen: 0 = choose, 1 = owner, 2 = worker.
    var entry by rememberSaveable { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") changes // re-read prefs on every change

    fun startDemo() = scope.launch {
        AppGraph.ownerRepository.clearLocalCache()
        DemoData.seed(AppGraph.db)
        prefs.demoMode = true
        prefs.role = Role.OWNER
    }
    fun ownerReady() {
        prefs.role = Role.OWNER
        SyncScheduler.schedulePeriodic(AppGraph.appContext)
    }

    when {
        prefs.role == null || (prefs.role == Role.OWNER && !AppGraph.ownerRepository.isSignedIn) -> when (entry) {
            1 -> {
                BackHandler { entry = 0 }
                LoginScreen(onSignedIn = { entry = 0; ownerReady() }, onBack = { entry = 0 })
            }
            2 -> {
                BackHandler { entry = 0 }
                WorkerCodeScreen(
                    onWorkerCode = { c -> prefs.pendingPairCode = c; prefs.role = Role.WORKER },
                    onBack = { entry = 0 },
                )
            }
            else -> RoleChoiceScreen(onOwner = { entry = 1 }, onWorker = { entry = 2 }, onDemo = { startDemo() })
        }

        prefs.role == Role.OWNER -> OwnerHome(openAlerts = openAlerts, onSignedOut = { entry = 0 })

        else -> {
            val vm: WorkerViewModel = viewModel()
            when {
                adminScreen -> {
                    BackHandler { adminScreen = false }
                    AdminUnlockScreen(vm, onClose = { adminScreen = false }, onReset = { adminScreen = false })
                }
                prefs.setupComplete -> TrackingStatusScreen(vm, onSupervisorAccess = { adminScreen = true })
                else -> WorkerSetupFlow(vm, onFinished = {}, onBack = { prefs.pendingPairCode = null; prefs.role = null })
            }
        }
    }
}
