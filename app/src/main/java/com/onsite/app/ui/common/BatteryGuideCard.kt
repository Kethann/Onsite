package com.onsite.app.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.onsite.app.core.BatteryGuide

/** Tailored steps for the detected manufacturer, with a picker to view others. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatteryGuideCard(modifier: Modifier = Modifier, allowVendorPicker: Boolean = true) {
    val context = LocalContext.current
    var vendor by remember { mutableStateOf(BatteryGuide.detect()) }
    val guide = remember(vendor) { BatteryGuide.guide(context, vendor) }
    var expanded by remember { mutableStateOf(false) }

    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Keep OnSite running", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Some phones close background apps to save battery. Follow these steps once per phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            if (allowVendorPicker) {
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(
                        value = guide.vendor.display, onValueChange = {}, readOnly = true,
                        label = { Text("Phone brand") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        BatteryGuide.Vendor.entries.forEach { v ->
                            DropdownMenuItem(text = { Text(v.display) }, onClick = { vendor = v; expanded = false })
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            guide.steps.forEachIndexed { i, s ->
                Row(Modifier.padding(vertical = 4.dp)) {
                    Text("${i + 1}.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(24.dp))
                    Text(s, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(
                onClick = { BatteryGuide.openBestSettings(context, guide) },
                modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
            ) { Text("Open battery settings") }
        }
    }
}
