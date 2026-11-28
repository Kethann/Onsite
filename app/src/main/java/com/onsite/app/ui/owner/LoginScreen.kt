package com.onsite.app.ui.owner

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.onsite.app.core.AppGraph
import com.onsite.app.data.remote.OwnerRepository
import com.onsite.app.ui.common.MinTouch
import kotlinx.coroutines.launch

/** Owner (supervisor) sign-in: email + password, with free "forgot password" recovery. */
@Composable
fun LoginScreen(onSignedIn: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf(AppGraph.prefs.lastOwnerEmail ?: OwnerRepository.DEFAULT_OWNER_EMAIL) }
    var password by rememberSaveable { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var register by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val repo = AppGraph.ownerRepository
    val emailOk = email.contains("@") && email.contains(".")
    val canSubmit = emailOk && password.length >= 6 && !busy

    fun submit() {
        busy = true; message = null
        scope.launch {
            try {
                if (register) repo.register(email, password) else repo.signIn(email, password)
                onSignedIn()
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong"
            }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(40.dp))
        Icon(Icons.Filled.LocationOn, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text("OnSite", style = MaterialTheme.typography.headlineMedium)
        Text(
            if (register) "Create a supervisor account" else "Supervisor sign in",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(28.dp))

        OutlinedTextField(
            email, { email = it.trim(); message = null }, label = { Text("Email") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            password, { password = it; message = null }, label = { Text("Password") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                        if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        if (showPassword) "Hide password" else "Show password",
                    )
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            supportingText = if (register) ({ Text("At least 6 characters.") }) else null,
            modifier = Modifier.fillMaxWidth(),
        )

        message?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }

        Spacer(Modifier.height(20.dp))
        Button(onClick = { submit() }, enabled = canSubmit, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp)) else Text(if (register) "Create account" else "Sign in")
        }

        if (!register) {
            TextButton(
                onClick = {
                    if (!emailOk) { message = "Enter your email above first, then tap this."; return@TextButton }
                    busy = true; message = null
                    scope.launch {
                        try { repo.sendPasswordReset(email); message = "Reset link sent to $email. Check your inbox." }
                        catch (e: Exception) { message = e.message ?: "Couldn't send the reset email." }
                        busy = false
                    }
                },
                modifier = Modifier.heightIn(min = MinTouch),
            ) { Text("Forgot password?") }
        }

        TextButton(onClick = { register = !register; message = null }, modifier = Modifier.heightIn(min = MinTouch)) {
            Text(if (register) "I already have an account" else "New supervisor? Create an account")
        }
        TextButton(onClick = onBack, modifier = Modifier.heightIn(min = MinTouch)) { Text("Back") }
    }
}
