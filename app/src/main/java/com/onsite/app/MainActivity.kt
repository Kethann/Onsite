package com.onsite.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import com.onsite.app.notifications.Notifications
import com.onsite.app.notifications.OwnerAlerts
import com.onsite.app.ui.AppRoot
import com.onsite.app.ui.UpdatePrompt
import com.onsite.app.ui.theme.OnSiteTheme

class MainActivity : ComponentActivity() {
    /** Counts notification taps, so every tap (even a repeat) takes the owner to Alerts. */
    private val openAlerts = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(Notifications.EXTRA_OPEN_ALERTS, false) == true) openAlerts.value++
        setContent {
            OnSiteTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot(openAlerts = openAlerts.value)
                    UpdatePrompt()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        OwnerAlerts.uiVisible = true
    }

    override fun onStop() {
        OwnerAlerts.uiVisible = false
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(Notifications.EXTRA_OPEN_ALERTS, false)) openAlerts.value++
    }
}
