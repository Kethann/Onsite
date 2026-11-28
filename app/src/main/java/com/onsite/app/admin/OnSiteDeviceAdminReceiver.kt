package com.onsite.app.admin

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.onsite.app.R
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import com.onsite.app.core.Role
import com.onsite.app.data.local.AlertType
import com.onsite.app.tracking.AlertManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Device Admin makes the app non-uninstallable until admin rights are removed.
 * The supported path to remove them is the PIN-gated screen in the app. If
 * someone removes them from system Settings instead, Android does not let us
 * block it — but we detect it in [onDisabled] and raise a tamper alert.
 */
class OnSiteDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        L.i("Device admin enabled")
        AppGraph.prefs.adminRemovalAuthorized = false
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        context.getString(R.string.device_admin_disable_warning)

    override fun onDisabled(context: Context, intent: Intent) {
        val prefs = AppGraph.prefs
        val authorized = prefs.adminRemovalAuthorized
        prefs.adminRemovalAuthorized = false
        if (authorized || prefs.role != Role.WORKER || !prefs.isPaired) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                AlertManager.raise(context, AlertType.ADMIN_DISABLED, "Removed from system settings without the PIN")
            } finally { pending.finish() }
        }
    }

    companion object {
        fun component(context: Context) = ComponentName(context, OnSiteDeviceAdminReceiver::class.java)

        fun isActive(context: Context): Boolean =
            context.getSystemService(DevicePolicyManager::class.java)?.isAdminActive(component(context)) == true

        fun enableIntent(context: Context): Intent =
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(context))
                .putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Stops OnSite from being uninstalled during your shift. Your supervisor's PIN is needed to remove it.",
                )

        /** Call only after the PIN has been verified. */
        fun removeAuthorized(context: Context) {
            AppGraph.prefs.adminRemovalAuthorized = true
            context.getSystemService(DevicePolicyManager::class.java)?.removeActiveAdmin(component(context))
        }
    }
}
