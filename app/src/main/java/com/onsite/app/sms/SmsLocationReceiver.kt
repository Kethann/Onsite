package com.onsite.app.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import com.onsite.app.core.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Owner phone: reads an incoming text sent by a worker phone that has no internet (see [SmsLocationCodec]) and puts
 * the position on the map. Works with the app closed. Every other text is ignored and left alone, so it still lands
 * in the normal messages app. Needs the RECEIVE_SMS permission, which the first-run permissions page asks for.
 */
class SmsLocationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (AppGraph.prefs.role != Role.OWNER) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val body = messages.joinToString("") { it.messageBody.orEmpty() } // a long text arrives in parts
        val parsed = SmsLocationCodec.parse(body, System.currentTimeMillis()) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AppGraph.ownerRepository.applySmsLocation(parsed)
            } catch (e: Exception) {
                L.w("SMS location failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}
