package com.onsite.app

import android.app.Application
import com.onsite.app.core.AppGraph
import com.onsite.app.core.Role
import com.onsite.app.data.remote.FirebaseProvider
import com.onsite.app.notifications.Notifications
import com.onsite.app.sync.SyncScheduler
import com.onsite.app.tracking.TrackingService

class OnSiteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        Notifications.createChannels(this)

        FirebaseProvider.crashlytics()?.apply {
            setCrashlyticsCollectionEnabled(!BuildConfig.DEBUG)
            setCustomKey("role", AppGraph.prefs.role?.name ?: "none")
        }

        val prefs = AppGraph.prefs
        when (prefs.role) {
            Role.WORKER -> if (prefs.isPaired && prefs.setupComplete && !prefs.unpairedRemotely) {
                SyncScheduler.schedulePeriodic(this)
                // Covers process restarts (e.g. after the OS reclaimed memory).
                TrackingService.start(this)
            }
            Role.OWNER -> {
                SyncScheduler.schedulePeriodic(this)
                com.onsite.app.notifications.OwnerAlertService.sync(this)
            }
            null -> Unit
        }
    }
}
