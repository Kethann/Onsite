package com.onsite.app.data.remote

import android.content.Context
import com.onsite.app.admin.OnSiteDeviceAdminReceiver
import com.onsite.app.core.AppGraph
import com.onsite.app.sync.SyncScheduler
import com.onsite.app.tracking.TrackingService

/**
 * Full worker-phone reset: stop tracking and syncing, release device-admin protection,
 * wipe local data and sign out. Used by the PIN-gated Sign out and when the owner logs
 * the worker out or removes them. Afterwards the app returns to the start screen.
 */
object WorkerReset {
    suspend fun perform(ctx: Context) {
        SyncScheduler.cancelAll(ctx)
        if (OnSiteDeviceAdminReceiver.isActive(ctx)) OnSiteDeviceAdminReceiver.removeAuthorized(ctx)
        AppGraph.ownerRepository.clearLocalCache()
        FirebaseProvider.auth()?.signOut()
        TrackingService.stop(ctx) // last: when called from the service itself this ends its own scope
        AppGraph.prefs.clearAll()
    }
}
