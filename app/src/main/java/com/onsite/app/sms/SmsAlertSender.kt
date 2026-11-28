package com.onsite.app.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.onsite.app.core.AppGraph
import com.onsite.app.core.DeviceStatus
import com.onsite.app.core.L
import com.onsite.app.data.local.AlertEventEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * SMS is a narrow fallback: only [com.onsite.app.data.local.AlertType.smsEligible]
 * alerts, only when the phone has cell service but no working data
 * connection, and at most once per alert type per [MIN_GAP_MS].
 */
object SmsAlertSender {
    const val MIN_GAP_MS = 30 * 60_000L

    fun canSend(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    /** Returns true if an SMS was handed to the radio. */
    fun sendIfNoData(context: Context, alert: AlertEventEntity, now: Long = System.currentTimeMillis()): Boolean {
        if (!alert.type.smsEligible) return false
        if (DeviceStatus.hasInternet(context)) return false // the normal sync path will deliver it
        if (!DeviceStatus.hasCellService(context)) return false
        if (!canSend(context)) return false
        val prefs = AppGraph.prefs
        val number = prefs.smsNumber?.takeIf { it.isNotBlank() } ?: return false
        if (now - prefs.lastSmsAt(alert.type.name) < MIN_GAP_MS) return false

        val text = format(alert)
        return try {
            smsManager(context).sendTextMessage(number, null, text, null, null)
            prefs.setLastSmsAt(alert.type.name, now)
            L.i("SMS alert sent: ${alert.type}")
            true
        } catch (e: Exception) {
            L.w("sendTextMessage failed", e)
            false
        }
    }

    /** Fits in one 160-char GSM SMS. */
    fun format(alert: AlertEventEntity): String {
        val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(alert.createdAt))
        val loc = if (alert.lat != null && alert.lng != null) " %.5f,%.5f".format(Locale.US, alert.lat, alert.lng) else ""
        return "OnSite ALERT $time: ${alert.workerName ?: "Worker"} - ${alert.type.label}.$loc".take(160)
    }

    @Suppress("DEPRECATION")
    private fun smsManager(context: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(SmsManager::class.java)
        else SmsManager.getDefault()
}
