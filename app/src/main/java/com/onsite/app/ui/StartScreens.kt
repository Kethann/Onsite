package com.onsite.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.onsite.app.data.remote.AccessCodes
import com.onsite.app.ui.common.MinTouch
import com.onsite.app.ui.worker.QrScanner

/** First screen after install: choose Owner or Worker. */
@Composable
fun RoleChoiceScreen(onOwner: () -> Unit, onWorker: () -> Unit, onDemo: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(56.dp))
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.onsite.app.R.drawable.ic_logo), "OnSite", Modifier.size(104.dp))
        Spacer(Modifier.height(12.dp))
        Text("OnSite", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
        Text("Site attendance & safety", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(48.dp))

        RoleCard(Icons.Filled.Dashboard, "Owner", "Manage sites and see your team.", onOwner)
        Spacer(Modifier.height(16.dp))
        RoleCard(Icons.Filled.Engineering, "Worker", "Link this phone with your code.", onWorker)

        Spacer(Modifier.height(32.dp))
        TextButton(onClick = onDemo, modifier = Modifier.heightIn(min = MinTouch)) { Text("Explore demo dashboard") }
        Spacer(Modifier.height(24.dp))
        Text("Version ${com.onsite.app.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RoleCard(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().heightIn(min = 96.dp).clickable(onClick = onClick)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(16.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Worker path: type or scan the code the owner gave them. */
@Composable
fun WorkerCodeScreen(onWorkerCode: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var code by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) scanning = true }

    fun submit(input: String) {
        val c = AccessCodes.normalize(input)
        if (AccessCodes.classify(c) == AccessCodes.Kind.WORKER) onWorkerCode(c)
        else error = "That code looks wrong. It should look like EMP101-7KQ2MX."
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))
        Icon(Icons.Filled.Key, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text("Enter your code", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Scan the QR code your supervisor shows you.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
                else camLauncher.launch(Manifest.permission.CAMERA)
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        ) {
            Icon(Icons.Filled.QrCodeScanner, null)
            Spacer(Modifier.width(8.dp))
            Text("Scan QR code")
        }
        Spacer(Modifier.height(16.dp))
        Text("or type the code", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.uppercase().take(14); error = null },
            label = { Text("Code") },
            placeholder = { Text("EMP101-7KQ2MX") },
            singleLine = true,
            isError = error != null,
            trailingIcon = {
                IconButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
                    else camLauncher.launch(Manifest.permission.CAMERA)
                }) { Icon(Icons.Filled.QrCodeScanner, "Scan QR code") }
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit(code) }),
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        Spacer(Modifier.height(20.dp))
        OutlinedButton(onClick = { submit(code) }, enabled = code.length >= 10,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Continue") }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onBack, modifier = Modifier.heightIn(min = MinTouch)) { Text("Back") }
    }

    if (scanning) {
        AlertDialog(
            onDismissRequest = { scanning = false },
            title = { Text("Scan code") },
            text = {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))) {
                    QrScanner(Modifier.fillMaxSize()) { scanned -> scanning = false; code = AccessCodes.normalize(scanned); submit(scanned) }
                }
            },
            confirmButton = { TextButton(onClick = { scanning = false }) { Text("Cancel") } },
        )
    }
}
