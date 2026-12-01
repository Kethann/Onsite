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
            if (alert.lat != null && alert.lng != null) prefs.setLastSmsAt(LOCATION_KEY, now) // it carried a location too
            L.i("SMS alert sent: ${alert.type}")
            true
        } catch (e: Exception) {
            L.w("sendTextMessage failed", e)
            false
        }
    }

    /**
     * No internet but mobile signal: text the worker's position to the owner, whose OnSite app turns the
     * coordinates into a pin on the map. At most one text every [LOCATION_GAP_MS] ([LIVE_GAP_MS] while live
     * tracking), so a long outage doesn't run up the SMS bill. Returns true if a text was handed to the radio.
     */
    fun sendLocationIfNoData(
        context: Context, lat: Double, lng: Double, battery: Int, note: String,
        live: Boolean, now: Long = System.currentTimeMillis(),
    ): Boolean {
        if (DeviceStatus.hasInternet(context)) return false // the normal sync path will deliver it
        if (!DeviceStatus.hasCellService(context)) return false
        if (!canSend(context)) return false
        val prefs = AppGraph.prefs
        val number = prefs.smsNumber?.takeIf { it.isNotBlank() } ?: return false
        val workerId = prefs.workerId ?: return false
        if (now - prefs.lastSmsAt(LOCATION_KEY) < (if (live) LIVE_GAP_MS else LOCATION_GAP_MS)) return false
        return try {
            smsManager(context).sendTextMessage(number, null, SmsLocationCodec.encode(workerId, lat, lng, now, battery, note), null, null)
            prefs.setLastSmsAt(LOCATION_KEY, now)
            L.i("SMS location sent (no data)")
            true
        } catch (e: Exception) {
            L.w("location SMS failed", e)
            false
        }
    }

    /** Fits in one 160-char GSM SMS. With a position it is also machine-readable (see [SmsLocationCodec]). */
    fun format(alert: AlertEventEntity): String {
        val workerId = alert.workerId
        if (alert.lat != null && alert.lng != null && workerId != null) {
            return SmsLocationCodec.encode(
                workerId, alert.lat, alert.lng, alert.createdAt, DeviceStatus.battery(AppGraph.appContext).percent,
                "ALERT ${alert.type.label} - ${alert.workerName ?: "Worker"}",
            )
        }
        val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(alert.createdAt))
        return "OnSite ALERT $time: ${alert.workerName ?: "Worker"} - ${alert.type.label}.".take(160)
    }

    private const val LOCATION_KEY = "LOC"
    const val LOCATION_GAP_MS = 10 * 60_000L
    const val LIVE_GAP_MS = 50_000L // live (amber/red zone, beyond the line, following): about every minute (a fix can land slightly early)

    @Suppress("DEPRECATION")
    private fun smsManager(context: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(SmsManager::class.java)
        else SmsManager.getDefault()
}
