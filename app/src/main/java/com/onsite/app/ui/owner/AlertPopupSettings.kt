package com.onsite.app.ui.owner

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.onsite.app.notifications.Notifications
import com.onsite.app.ui.common.MinTouch

@Composable
fun AlertPopupSettings(vm: OwnerViewModel) {
    val context = LocalContext.current
    val live by vm.liveAlerts.collectAsState()
    var recheck by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { recheck++ }
    val canPost = remember(recheck) { Notifications.canPost(context) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Notifications", style = MaterialTheme.typography.titleMedium)

            if (!canPost) {
                Spacer(Modifier.height(8.dp))
                Text("Notifications are off — alerts can't pop up.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                OutlinedButton(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
                ) { Text("Turn on notifications") }
            }

            if (!vm.isDemo) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Live alerts", style = MaterialTheme.typography.bodyLarge)
                        Text(if (live) "Arrive within seconds" else "Checked every 15 min",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = live, onCheckedChange = vm::setLiveAlerts)
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { vm.sendTestAlert() }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                Text("Send test alert")
            }
        }
    }
}
