package com.onsite.app.ui.owner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.ui.common.EmptyState

@Composable
fun SitesScreen(vm: OwnerViewModel, onEdit: (String) -> Unit) {
    val sites by vm.sites.collectAsState()
    val workers by vm.workers.collectAsState()
    var toDelete by remember { mutableStateOf<SiteEntity?>(null) }

    Box(Modifier.fillMaxSize()) {
        if (sites.isEmpty()) {
            EmptyState(Icons.Filled.Place, "No sites yet", "Draw your first work site on the map — a circle or a custom shape.",
                "+ Add Site") { onEdit("new") }
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(sites, key = { it.id }) { s ->
                    val count = workers.orEmpty().count { it.siteId == s.id }
                    Card(Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable { onEdit(s.id) }) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(s.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    listOf(
                                        (if (s.type == SiteType.CIRCLE) "Circle · ${com.onsite.app.ui.common.formatDistance(s.radiusM)}" else "Shape · ${s.polygon.size} points") +
                                            listOfNotNull("L2".takeIf { s.layer2.size >= 3 }, "L3".takeIf { s.layer3.size >= 3 })
                                                .takeIf { it.isNotEmpty() }?.joinToString(" + ", prefix = " · layers ").orEmpty(),
                                        "$count worker${if (count == 1) "" else "s"}",
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { toDelete = s }) { Icon(Icons.Filled.Delete, "Delete ${s.name}") }
                        }
                    }
                }
            }
            ExtendedFloatingActionButton(
                onClick = { onEdit("new") }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add site") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
    }
    toDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete ${s.name}?") },
            text = { Text("Workers assigned here will show \"No site assigned\" until you move them.") },
            confirmButton = { TextButton(onClick = { vm.deleteSite(s.id); toDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } },
        )
    }
}
