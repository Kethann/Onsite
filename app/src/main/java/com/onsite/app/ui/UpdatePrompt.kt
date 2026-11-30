package com.onsite.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import com.onsite.app.update.SilentInstaller
import com.onsite.app.update.UpdateChecker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

object UpdateController {
    sealed interface State {
        data object None : State
        data class Available(val info: UpdateChecker.UpdateInfo) : State
        data class Downloading(val info: UpdateChecker.UpdateInfo, val progress: Float) : State
        data class Ready(val info: UpdateChecker.UpdateInfo, val file: File) : State
        data class Failed(val info: UpdateChecker.UpdateInfo, val message: String) : State
    }

    val state = MutableStateFlow<State>(State.None)

    suspend fun checkNow(respectDismissed: Boolean = false): Boolean {
        val info = UpdateChecker.check() ?: return false
        if (respectDismissed && AppGraph.prefs.dismissedUpdateVersion >= info.versionCode) return false
        state.value = State.Available(info)
        return true
    }

    suspend fun download(context: Context, info: UpdateChecker.UpdateInfo) {
        state.value = State.Downloading(info, 0f)
        state.value = try {
            val f = UpdateChecker.download(context, info) { p -> state.value = State.Downloading(info, p) }
            State.Ready(info, f)
        } catch (e: Exception) {
            State.Failed(info, e.message ?: "Download failed")
        }
    }

    /**
     * Background auto-update: checks the server and, if a newer APK exists,
     * downloads and installs it with no UI. Silent on Android 12+ once OnSite was
     * granted "install unknown apps" during setup; a no-op if that grant is missing
     * (the setup step makes it mandatory, so in normal use it is always present).
     */
    suspend fun autoUpdate(context: Context, force: Boolean = false) {
        val info = UpdateChecker.check() ?: return
        if (!UpdateChecker.canInstall(context)) { L.w("autoUpdate: install permission not granted, skipping"); return }
        // Save battery and data: not on a nearly flat phone, and not more than once every 6 h per version
        // (so an install that keeps failing can't re-download the APK every 15 minutes).
        val prefs = AppGraph.prefs
        val battery = com.onsite.app.core.DeviceStatus.battery(context)
        if (!force && !battery.charging && battery.percent < 25) { L.i("autoUpdate: battery low, later"); return }
        val now = System.currentTimeMillis()
        if (!force && prefs.updateAttemptVersion == info.versionCode && now - prefs.updateAttemptAt < 6 * 60 * 60_000L) return
        prefs.updateAttemptVersion = info.versionCode
        prefs.updateAttemptAt = now
        val apk = try { UpdateChecker.download(context, info) { } } catch (e: Exception) { L.w("autoUpdate download failed", e); return }
        if (SilentInstaller.silentSupported()) SilentInstaller.install(context, apk)
        else UpdateChecker.install(context, apk) // API < 31: OS shows its one confirm screen
    }

    /**
     * Run every time the app comes to the front. If a newer version exists:
     *  - first try the quiet way (silent install when Android allows it);
     *  - if that didn't finish the job (the app is still the old version 30 s later), or an earlier background
     *    attempt already failed, or install permission is missing: show the "Update available" pop-up, so the worker
     *    can always finish the update with a tap instead of seeing nothing.
     */
    suspend fun autoUpdateOrPrompt(context: Context) {
        val info = UpdateChecker.check() ?: return
        val prefs = AppGraph.prefs
        val triedBefore = prefs.updateAttemptVersion == info.versionCode
        if (UpdateChecker.canInstall(context) && !triedBefore) {
            autoUpdate(context)
            kotlinx.coroutines.delay(30_000) // an installed update restarts the app long before this
            if (state.value is State.None && UpdateChecker.check() != null) state.value = State.Available(info)
        } else if (state.value is State.None) {
            state.value = State.Available(info)
        }
    }

    fun dismiss() {
        (state.value as? State.Available)?.let { AppGraph.prefs.dismissedUpdateVersion = it.info.versionCode }
        state.value = State.None
    }
}

/** Launch-time check + "Update available — tap to install" dialog (standard system installer). */
@Composable
fun UpdatePrompt() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by UpdateController.state.collectAsState()
    // While the app is on screen (login, setup or the worker screen alike): pick up the owner's "please update" ask
    // straight away and re-check about every 45 s, so a push shows a pop-up without anyone reopening the app.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        val job = scope.launch {
            var first = true
            while (true) {
                val prefs = AppGraph.prefs
                if (prefs.role == com.onsite.app.core.Role.WORKER && prefs.isPaired) {
                    runCatching { AppGraph.workerRepository.refreshFromServer() }
                }
                var shown = false
                if (prefs.updatePushAt > prefs.updatePushHandledAt) {
                    prefs.updatePushHandledAt = prefs.updatePushAt
                    // The owner asked: show the pop-up now, even if "Later" was tapped before.
                    shown = UpdateController.state.value !is UpdateController.State.None ||
                        UpdateController.checkNow(respectDismissed = false)
                }
                if (first && !shown) launch { UpdateController.autoUpdateOrPrompt(context) }
                first = false
                kotlinx.coroutines.delay(45_000)
            }
        }
        onPauseOrDispose { job.cancel() }
    }

    when (val s = state) {
        UpdateController.State.None -> Unit
        is UpdateController.State.Available -> AlertDialog(
            onDismissRequest = { UpdateController.dismiss() },
            title = { Text("Update available") },
            text = { Text("OnSite ${s.info.versionName} is ready.${if (s.info.notes.isNotBlank()) "\n\n${s.info.notes}" else ""}") },
            confirmButton = { TextButton(onClick = { scope.launch { UpdateController.download(context, s.info) } }) { Text("Download") } },
            dismissButton = { TextButton(onClick = { UpdateController.dismiss() }) { Text("Later") } },
        )
        is UpdateController.State.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading update…") },
            text = {
                Column {
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("${(s.progress * 100).toInt()}%")
                }
            },
            confirmButton = {},
        )
        is UpdateController.State.Ready -> AlertDialog(
            onDismissRequest = { UpdateController.state.value = UpdateController.State.None },
            title = { Text("Update available — tap to install") },
            text = {
                Text(
                    if (UpdateChecker.canInstall(context)) "Android will ask you to confirm the install."
                    else "First allow OnSite to install updates, then come back and tap Install."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (UpdateChecker.canInstall(context)) UpdateChecker.install(context, s.file)
                    else context.startActivity(UpdateChecker.installPermissionIntent(context))
                }) { Text("Install") }
            },
            dismissButton = { TextButton(onClick = { UpdateController.state.value = UpdateController.State.None }) { Text("Later") } },
        )
        is UpdateController.State.Failed -> AlertDialog(
            onDismissRequest = { UpdateController.state.value = UpdateController.State.None },
            title = { Text("Update failed") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = { scope.launch { UpdateController.download(context, s.info) } }) { Text("Retry") } },
            dismissButton = { TextButton(onClick = { UpdateController.state.value = UpdateController.State.None }) { Text("Close") } },
        )
    }
}
