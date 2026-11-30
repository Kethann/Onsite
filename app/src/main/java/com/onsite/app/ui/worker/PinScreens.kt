package com.onsite.app.ui.worker

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Password
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.onsite.app.admin.OnSiteDeviceAdminReceiver
import com.onsite.app.core.PinHasher
import com.onsite.app.core.SecurePrefs
import com.onsite.app.ui.common.MinTouch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun PinField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(8)) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Supervisor chooses the PIN during setup. Only a salted SHA-256 hash is stored. */
@Composable
fun SetPinScreen(step: String, saving: Boolean = false, serverError: String? = null, onSet: (String) -> Unit) {
    var pin by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(32.dp))
        Text(step, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Icon(Icons.Filled.Password, null, Modifier.height(72.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text("Supervisor PIN", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Supervisor: choose a 4–8 digit PIN. It's needed to turn off device protection or unlink this phone. " +
                "Your owner can also see it in the OnSite owner app. Don't share it with the worker.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(24.dp))
        PinField(pin, { pin = it; error = null }, "New PIN")
        Spacer(Modifier.height(12.dp))
        PinField(confirm, { confirm = it; error = null }, "Confirm PIN")
        (error ?: serverError)?.let { Spacer(Modifier.height(8.dp)); Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(24.dp))
        Button(
            enabled = !saving,
            onClick = {
                error = when {
                    !PinHasher.isValidPin(pin) -> "PIN must be 4 to 8 digits."
                    pin != confirm -> "The PINs don't match."
                    pin.toSet().size == 1 || "0123456789".contains(pin) || "9876543210".contains(pin) -> "Choose a less predictable PIN."
                    else -> null
                }
                if (error == null) onSet(pin)
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text(if (saving) "Saving…" else "Save PIN") }
    }
}

/**
 * PIN-gated admin screen (reached by long-pressing the logo on the tracking
 * screen). Removing Device Admin here is the supported pre-uninstall path.
 */
@Composable
fun AdminUnlockScreen(vm: WorkerViewModel, onClose: () -> Unit, onReset: () -> Unit) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var unlocked by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var adminActive by remember { mutableStateOf(OnSiteDeviceAdminReceiver.isActive(context)) }
    var confirmReset by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Spacer(Modifier.height(24.dp))
        Icon(Icons.Filled.Lock, null, Modifier.height(56.dp).align(Alignment.CenterHorizontally), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text("Supervisor access", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.align(Alignment.CenterHorizontally))
        Spacer(Modifier.height(24.dp))

        if (!unlocked) {
            PinField(pin, { pin = it; message = null }, "Supervisor PIN")
            message?.let { Spacer(Modifier.height(8.dp)); Text(it, color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    when (val r = vm.checkPin(pin)) {
                        SecurePrefs.PinResult.Ok -> { unlocked = true; message = null }
                        is SecurePrefs.PinResult.Wrong -> message = "Wrong PIN. ${r.attemptsLeft} attempts left."
                        is SecurePrefs.PinResult.LockedOut -> message = "Too many attempts. Try again after " +
                            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(r.untilMillis)) + "."
                    }
                    pin = ""
                },
                enabled = pin.length >= 4,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text("Unlock") }
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Device protection", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (adminActive) "On — the app can't be uninstalled." else "Off — the app can now be uninstalled from Settings.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (adminActive) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { OnSiteDeviceAdminReceiver.removeAuthorized(context); adminActive = false },
                            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
                        ) { Text("Turn off device protection") }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Unlink this phone", style = MaterialTheme.typography.titleMedium)
                    Text("Stops tracking, removes protection and erases all OnSite data from this phone.", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { confirmReset = true },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch),
                    ) { Text("Unlink and reset") }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = MinTouch)) { Text("Close") }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Unlink this phone?") },
            text = { Text("Tracking stops immediately. You'll need a new pairing code to link it again.") },
            confirmButton = { TextButton(onClick = { confirmReset = false; vm.unpairAndReset(onReset) }) { Text("Unlink") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Worker "Sign out": nothing happens until the supervisor PIN is entered.
 * Reuses the same attempt limit / lockout as the admin screen, then runs the
 * full unlink-and-reset and returns the phone to the first screen.
 */
@Composable
fun SupervisorSignOutDialog(vm: WorkerViewModel, onDismiss: () -> Unit, onSignedOut: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Supervisor sign out") },
        text = {
            Column {
                Text("Enter the supervisor PIN to sign this phone out. Tracking will stop and this phone will be unlinked.")
                Spacer(Modifier.height(12.dp))
                PinField(pin, { pin = it; message = null }, "Supervisor PIN")
                message?.let { Spacer(Modifier.height(8.dp)); Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = pin.length >= 4,
                onClick = {
                    when (val r = vm.checkPin(pin)) {
                        SecurePrefs.PinResult.Ok -> vm.unpairAndReset(onSignedOut)
                        is SecurePrefs.PinResult.Wrong -> message = "Wrong PIN. ${r.attemptsLeft} attempts left."
                        is SecurePrefs.PinResult.LockedOut -> message = "Too many attempts. Try again after " +
                            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(r.untilMillis)) + "."
                    }
                    pin = ""
                },
            ) { Text("Sign out") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
