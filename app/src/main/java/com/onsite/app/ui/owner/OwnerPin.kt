package com.onsite.app.ui.owner

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import com.onsite.app.ui.common.MinTouch
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.onsite.app.core.AppGraph
import com.onsite.app.core.PinHasher
import com.onsite.app.core.SecurePrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun PinInput(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value, { onChange(it.filter(Char::isDigit).take(8)) }, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun SecurePrefs.PinResult.errorText(): String? = when (this) {
    SecurePrefs.PinResult.Ok -> null
    is SecurePrefs.PinResult.Wrong -> "Wrong PIN. $attemptsLeft attempts left."
    is SecurePrefs.PinResult.LockedOut -> "Too many attempts. Try again after " +
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(untilMillis)) + "."
}

/**
 * Confirmation for sensitive owner actions (log out / re-pair / remove a worker).
 * Always asks to confirm; if the owner has set an action PIN, that PIN is required too.
 */
@Composable
fun OwnerActionGate(
    title: String, text: String, confirmLabel: String,
    onConfirmed: () -> Unit, onDismiss: () -> Unit,
) {
    val prefs = AppGraph.prefs
    val needsPin = prefs.hasPin
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(text)
                if (needsPin) {
                    Spacer(Modifier.height(12.dp))
                    PinInput(pin, { pin = it; error = null }, "Your action PIN")
                    error?.let { Spacer(Modifier.height(8.dp)); Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !needsPin || pin.length >= 4,
                onClick = {
                    if (!needsPin) { onConfirmed(); return@TextButton }
                    val r = prefs.checkPin(pin)
                    pin = ""
                    if (r == SecurePrefs.PinResult.Ok) onConfirmed() else error = r.errorText()
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Settings card where the owner sets or changes the action PIN. */
@Composable
fun ActionPinCard() {
    val prefs = AppGraph.prefs
    var open by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val hasPin = prefs.hasPin

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            Text("Action PIN", style = MaterialTheme.typography.titleMedium)
            Text(
                if (hasPin) "Required before logging out, re-pairing or removing a worker."
                else "Not set. Set a 4–8 digit PIN so only you can log out, re-pair or remove workers.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (saved) Text("PIN saved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            OutlinedButton(onClick = { open = true; saved = false }, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) { Text(if (hasPin) "Change PIN" else "Set PIN") }
        }
    }

    if (open) {
        var current by remember { mutableStateOf("") }
        var pin by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(if (hasPin) "Change action PIN" else "Set action PIN") },
            text = {
                Column {
                    if (hasPin) { PinInput(current, { current = it; error = null }, "Current PIN"); Spacer(Modifier.height(8.dp)) }
                    PinInput(pin, { pin = it; error = null }, "New PIN (4–8 digits)")
                    Spacer(Modifier.height(8.dp))
                    PinInput(confirm, { confirm = it; error = null }, "Repeat new PIN")
                    error?.let { Spacer(Modifier.height(8.dp)); Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when {
                        hasPin && prefs.checkPin(current) != SecurePrefs.PinResult.Ok -> error = "Current PIN is wrong."
                        !PinHasher.isValidPin(pin) -> error = "Use 4 to 8 digits."
                        pin != confirm -> error = "The two PINs don't match."
                        else -> { prefs.setPin(pin); saved = true; open = false }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
        )
    }
}
