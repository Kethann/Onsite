package com.onsite.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import com.onsite.app.core.L
import java.io.File

/**
 * Installs a self-update through [PackageInstaller]. On Android 12+ (API 31) the
 * app is the installer of record for its own package, so the session can set
 * `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` and the update installs with
 * no dialog, no notification and no tap — provided OnSite was granted
 * "install unknown apps" once (the mandatory setup step).
 *
 * On API < 31 the OS always shows its confirm screen; [UpdateChecker.install] is
 * used there instead. The requires-permission check stays with the caller.
 */
object SilentInstaller {

    private const val ACTION_INSTALL_RESULT = "com.onsite.app.INSTALL_RESULT"

    /** True when a fully silent self-update is possible on this OS version. */
    fun silentSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /**
     * Streams [apk] into a PackageInstaller session and commits it. Returns true
     * when the session was handed to the OS (the actual install then completes
     * asynchronously; the app is replaced and the process restarts on success).
     */
    fun install(context: Context, apk: File): Boolean = runCatching {
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            // Android 14+: ask to be the "update owner" so later updates from us are not second-guessed by the system.
            if (Build.VERSION.SDK_INT >= 34) setRequestUpdateOwnership(true)
        }
        val sessionId = pi.createSession(params)
        pi.openSession(sessionId).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("onsite", 0, apk.length()).use { output ->
                    input.copyTo(output, 64 * 1024)
                    session.fsync(output)
                }
            }
            val intent = Intent(ACTION_INSTALL_RESULT).setPackage(context.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        }
        L.i("Silent update session $sessionId committed")
        true
    }.onFailure { L.w("Silent install failed", it) }.getOrDefault(false)

    /**
     * Receives the PackageInstaller callback. For a self-update the success path
     * usually never fires here (the process is killed and replaced); this mainly
     * surfaces failures and any STATUS_PENDING_USER_ACTION fallback.
     */
    class ResultReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    // Only happens if silent install wasn't allowed; launch the confirm screen.
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { runCatching { context.startActivity(it) } }
                }
                PackageInstaller.STATUS_SUCCESS -> L.i("Update installed")
                else -> L.w("Update install status=$status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            }
        }
    }
}
