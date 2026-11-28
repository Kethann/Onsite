package com.onsite.app.ui.worker

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.onsite.app.BuildConfig
import com.onsite.app.core.AppGraph
import com.onsite.app.data.remote.FirebaseProvider
import com.onsite.app.ui.common.MinTouch

@Composable
fun PairingScreen(vm: WorkerViewModel, step: String, onPaired: () -> Unit) {
    val context = LocalContext.current
    val state by vm.pairState.collectAsState()
    // A code typed on the start screen is carried over and submitted automatically.
    val pending = remember { AppGraph.prefs.pendingPairCode }
    var tab by rememberSaveable { mutableIntStateOf(if (pending != null) 1 else 0) }
    var code by rememberSaveable { mutableStateOf(pending.orEmpty()) }
    LaunchedEffect(pending) { if (pending != null && state is PairState.Idle) vm.pair(pending) }
    var camGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { camGranted = it }

    if (state is PairState.Success) {
        LaunchedEffect(Unit) { AppGraph.prefs.pendingPairCode = null }
        val p = (state as PairState.Success).pairing
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.height(72.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("Phone linked", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(
                listOfNotNull(p.workerName.ifBlank { null }, p.siteName?.let { "Site: $it" }, p.shift?.let { "Shift: $it" })
                    .joinToString("\n"),
                textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(32.dp))
            Button(onClick = onPaired, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Continue setup") }
        }
        return
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text(step, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        Text("Link this phone", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Scan the QR code your supervisor shows you, or type the code (it looks like EMP101-7KQ2MX).",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Scan QR") }, modifier = Modifier.heightIn(min = MinTouch))
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Enter code") }, modifier = Modifier.heightIn(min = MinTouch))
        }
        Spacer(Modifier.height(16.dp))

        if (tab == 0) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (camGranted) {
                    QrScanner(Modifier.fillMaxSize()) { scanned -> vm.pair(scanned) }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Camera access is needed to scan the code.", textAlign = TextAlign.Center)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { camLauncher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.heightIn(min = MinTouch)) {
                            Text("Allow camera")
                        }
                    }
                }
            }
        } else {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().take(14); vm.resetPairError() },
                label = { Text("Pairing code") },
                placeholder = { Text("EMP101-7KQ2MX") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { vm.pair(code) }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { vm.pair(code) }, enabled = code.length >= 10 && state !is PairState.Working,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text("Link phone") }
        }

        Spacer(Modifier.height(16.dp))
        when (val s = state) {
            PairState.Working -> Row { CircularProgressIndicator(Modifier.height(24.dp)); Text("  Linking…") }
            is PairState.Error -> Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            else -> Unit
        }

        if (BuildConfig.DEBUG && !FirebaseProvider.available) {
            Spacer(Modifier.height(24.dp))
            Text(
                "Debug build without Firebase: you can link to a local demo site (150 m around your current location) to preview tracking.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { vm.debugLocalPair() }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
                Text("Use local demo site (debug)")
            }
        }
    }
}

@Composable
private fun Row(content: @Composable () -> Unit) =
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) { content() }

@Composable
fun TextLink(text: String, onClick: () -> Unit) = TextButton(onClick = onClick, modifier = Modifier.heightIn(min = MinTouch)) { Text(text) }
