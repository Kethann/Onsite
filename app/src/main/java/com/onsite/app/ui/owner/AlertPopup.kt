package com.onsite.app.ui.owner

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertSeverity
import com.onsite.app.notifications.OwnerAlerts
import com.onsite.app.ui.common.relativeTime

/**
 * In-app pop-up for alerts that arrive while the owner has the app open.
 * Alerts queue up; the newest critical one is shown first.
 */
@Composable
fun AlertPopupHost(
    onViewOnMap: (workerId: String) -> Unit,
    onOpenAlerts: () -> Unit,
    onRead: (String) -> Unit,
    /** Live status: asks the phone(s) for a location right now. null = all workers. */
    onLiveStatus: (workerId: String?) -> Unit,
) {
    val queue = remember { mutableStateListOf<AlertEventEntity>() }
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(Unit) {
        OwnerAlerts.popups.collect { a ->
            queue.add(a)
            queue.sortWith(compareBy<AlertEventEntity> { it.severity != AlertSeverity.CRITICAL }.thenByDescending { it.createdAt })
            if (a.severity != AlertSeverity.INFO) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                beep(a.severity == AlertSeverity.CRITICAL)
            }
        }
    }

    val a = queue.firstOrNull() ?: return
    val critical = a.severity == AlertSeverity.CRITICAL
    fun close() { queue.remove(a) }

    AlertDialog(
        onDismissRequest = { close() },
        icon = { Icon(a.type.icon(), null, tint = if (critical) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) },
        title = {
            Text(
                a.type.label,
                color = if (critical) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column {
                Text(a.workerName ?: "Worker", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                // Messages are "Name: Label — detail"; the name and label are already shown above.
                val detail = a.message.removePrefix("${a.workerName}: ").removePrefix(a.type.label).removePrefix(" — ")
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    listOf(relativeTime(a.createdAt), when (a.severity) {
                        AlertSeverity.CRITICAL -> "Critical"; AlertSeverity.WARNING -> "Warning"; AlertSeverity.INFO -> "Info"
                    }).joinToString(" · ") + if (queue.size > 1) " · ${queue.size - 1} more waiting" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            val wid = a.workerId
            val group = wid == null && a.type == com.onsite.app.data.local.AlertType.MASS_MOVEMENT
            Button(
                onClick = {
                    onRead(a.id); close()
                    // Live status: ask the phone(s) for a fresh fix straight away, then show the map.
                    when {
                        wid != null -> { onLiveStatus(wid); onViewOnMap(wid) }
                        group -> { onLiveStatus(null); onViewOnMap("all") }
                        else -> onOpenAlerts()
                    }
                },
                colors = if (critical) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
            ) { Text(if (wid != null || group) "Live status" else "Open alerts") }
        },
        dismissButton = {
            if (queue.size > 1) TextButton(onClick = { queue.clear() }) { Text("Dismiss all") }
            else TextButton(onClick = { close() }) { Text("Dismiss") }
        },
    )
}

private fun beep(critical: Boolean) {
    runCatching {
        val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
        tg.startTone(if (critical) ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK else ToneGenerator.TONE_PROP_BEEP2, if (critical) 1200 else 300)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ tg.release() }, 1500)
    }
}
