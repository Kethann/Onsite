package com.onsite.app.ui.owner

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalContext
import com.onsite.app.notifications.Notifications
import com.onsite.app.notifications.OwnerAlertService
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("overview", "Overview", Icons.Filled.Groups),
    Tab("map", "Map", Icons.Filled.Map),
    Tab("alerts", "Alerts", Icons.Filled.Notifications),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OwnerHome(openAlerts: Boolean, onSignedOut: () -> Unit, vm: OwnerViewModel = viewModel()) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route.orEmpty()
    val unread by vm.unreadCount.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val topLevel = tabs.any { route.startsWith(it.route) }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    // Android 13+: alerts can't pop up without the notification permission — ask once on arrival.
    val context = LocalContext.current
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !Notifications.canPost(context)) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        Notifications.createChannels(context) // role is OWNER by now → adds the alert channels
        OwnerAlertService.sync(context)
    }
    LaunchedEffect(openAlerts) { if (openAlerts) nav.navigate("alerts") { launchSingleTop = true } }

    fun goTab(r: String) = nav.navigate(r) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(when {
                        route.startsWith("overview") -> if (vm.isDemo) "OnSite · Demo" else "OnSite"
                        route.startsWith("map") -> "Map"
                        route.startsWith("alerts") -> "Alerts"
                        route.startsWith("sites") -> "Sites"
                        route.startsWith("site/") -> "Site editor"
                        route.startsWith("workers") -> "Workers"
                        route.startsWith("worker/") -> "Worker"
                        route.startsWith("settings") -> "Settings"
                        else -> "OnSite"
                    })
                },
                navigationIcon = {
                    if (!topLevel) IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                actions = {
                    if (topLevel) {
                        IconButton(onClick = { nav.navigate("sites") }) { Icon(Icons.Filled.Place, "Sites") }
                        IconButton(onClick = { nav.navigate("workers") }) { Icon(Icons.Filled.People, "Workers") }
                        IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Filled.Settings, "Settings") }
                    }
                },
            )
        },
        bottomBar = {
            if (topLevel) NavigationBar {
                tabs.forEach { t ->
                    NavigationBarItem(
                        selected = route.startsWith(t.route),
                        onClick = { goTab(t.route) },
                        label = { Text(t.label) },
                        icon = {
                            if (t.route == "alerts" && unread > 0) {
                                BadgedBox(badge = { Badge { Text(if (unread > 99) "99+" else "$unread") } }) { Icon(t.icon, t.label) }
                            } else Icon(t.icon, t.label)
                        },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        AlertPopupHost(
            onViewOnMap = { wid -> nav.navigate("map?focus=$wid") { launchSingleTop = true } },
            onOpenAlerts = { goTab("alerts") },
            onRead = vm::markRead,
            onLiveStatus = { vm.requestLive(it) },
        )
        NavHost(nav, startDestination = "overview", modifier = Modifier.padding(pad)) {
            composable("overview") {
                OverviewScreen(vm,
                    onWorkerClick = { nav.navigate("map?focus=$it") { launchSingleTop = true } },
                    onAddWorker = { nav.navigate("workers?add=true") })
            }
            composable(
                "map?focus={focus}",
                arguments = listOf(navArgument("focus") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { e -> MapScreen(vm, focusWorkerId = e.arguments?.getString("focus")) }
            composable("alerts") { AlertsScreen(vm, onAlertClick = { wid -> nav.navigate("map?focus=$wid") }) }
            composable("sites") { SitesScreen(vm, onEdit = { nav.navigate("site/$it") }) }
            composable("site/{id}") { e -> SiteEditorScreen(vm, siteId = e.arguments?.getString("id")!!, onDone = { nav.popBackStack() }) }
            composable(
                "workers?add={add}",
                arguments = listOf(navArgument("add") { type = NavType.BoolType; defaultValue = false }),
            ) { e ->
                WorkersScreen(vm, startAdding = e.arguments?.getBoolean("add") == true,
                    onOpen = { nav.navigate("worker/$it") }, onCreateSite = { nav.navigate("site/new") })
            }
            composable("worker/{id}") { e -> WorkerDetailScreen(vm, workerId = e.arguments?.getString("id")!!, onRemoved = { nav.popBackStack() }) }
            composable("settings") { SettingsScreen(vm, onSignedOut = onSignedOut) }
        }
    }
}
