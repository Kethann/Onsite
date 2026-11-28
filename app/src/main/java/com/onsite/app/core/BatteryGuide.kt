package com.onsite.app.core

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Many OEM skins kill background apps regardless of Android's own battery
 * whitelist. This maps the device manufacturer to plain-language steps and
 * the best-known settings screen to open (with fallbacks if it doesn't exist).
 */
object BatteryGuide {

    enum class Vendor(val display: String) {
        XIAOMI("Xiaomi / Redmi / POCO (MIUI / HyperOS)"),
        OPPO("Oppo / Realme / OnePlus (ColorOS)"),
        VIVO("Vivo / iQOO (Funtouch / OriginOS)"),
        SAMSUNG("Samsung (One UI)"),
        HUAWEI("Huawei / Honor (EMUI / MagicOS)"),
        STOCK("Android (Pixel, Motorola, Nokia and others)"),
    }

    data class Guide(val vendor: Vendor, val steps: List<String>, val intents: List<Intent>)

    fun detect(manufacturer: String = DeviceStatus.manufacturer, brand: String = android.os.Build.BRAND.orEmpty().lowercase()): Vendor {
        val m = "$manufacturer $brand"
        return when {
            listOf("xiaomi", "redmi", "poco").any { it in m } -> Vendor.XIAOMI
            listOf("oppo", "realme", "oneplus").any { it in m } -> Vendor.OPPO
            listOf("vivo", "iqoo").any { it in m } -> Vendor.VIVO
            "samsung" in m -> Vendor.SAMSUNG
            listOf("huawei", "honor").any { it in m } -> Vendor.HUAWEI
            else -> Vendor.STOCK
        }
    }

    fun guide(context: Context, vendor: Vendor = detect()): Guide {
        val pkg = context.packageName
        val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
        val steps = when (vendor) {
            Vendor.XIAOMI -> listOf(
                "Open Settings → Apps → Manage apps → OnSite.",
                "Turn ON \"Autostart\".",
                "Tap \"Battery saver\" (or \"Battery\") and choose \"No restrictions\".",
                "Open Recent apps, long-press OnSite and tap the lock icon so it isn't cleared.",
            )
            Vendor.OPPO -> listOf(
                "Open Settings → Apps → App management → OnSite.",
                "Tap \"Battery usage\" and turn ON \"Allow background activity\" and \"Allow auto launch\".",
                "If present, turn OFF \"Optimise battery use\" for OnSite.",
                "In Recent apps, pull down on OnSite (or tap ⋮ → Lock) to lock it.",
            )
            Vendor.VIVO -> listOf(
                "Open Settings → Battery → Background power consumption management.",
                "Find OnSite and choose \"Allow high background power consumption\" / \"Don't restrict\".",
                "Open i Manager → App manager → Autostart manager and turn ON OnSite.",
                "Lock OnSite in Recent apps.",
            )
            Vendor.SAMSUNG -> listOf(
                "Open Settings → Apps → OnSite → Battery.",
                "Choose \"Unrestricted\".",
                "Open Settings → Battery → Background usage limits and make sure OnSite is NOT in \"Sleeping apps\" or \"Deep sleeping apps\".",
                "Turn OFF \"Put unused apps to sleep\".",
            )
            Vendor.HUAWEI -> listOf(
                "Open Settings → Battery → App launch.",
                "Find OnSite, turn OFF \"Manage automatically\".",
                "In the pop-up, turn ON Auto-launch, Secondary launch and Run in background.",
            )
            Vendor.STOCK -> listOf(
                "Open Settings → Apps → OnSite → Battery (or \"App battery usage\").",
                "Choose \"Unrestricted\" (or \"Don't optimise\").",
            )
        }
        val vendorIntents = when (vendor) {
            Vendor.XIAOMI -> listOf(
                component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                Intent("miui.intent.action.POWER_HIDE_MODE_APP_LIST").addCategory(Intent.CATEGORY_DEFAULT),
            )
            Vendor.OPPO -> listOf(
                component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                component("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            )
            Vendor.VIVO -> listOf(
                component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            )
            Vendor.SAMSUNG -> listOf(
                component("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            )
            Vendor.HUAWEI -> listOf(
                component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                component("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            )
            Vendor.STOCK -> emptyList()
        }
        return Guide(vendor, steps, vendorIntents + appDetails)
    }

    private fun component(pkg: String, cls: String) = Intent().setComponent(ComponentName(pkg, cls))

    /** Opens the first intent in the guide that resolves on this device. */
    fun openBestSettings(context: Context, guide: Guide): Boolean {
        for (i in guide.intents) {
            val ok = runCatching {
                context.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    /** The system "Allow OnSite to always run in background?" dialog. */
    @SuppressLint("BatteryLife") // justified: continuous workforce tracking during shifts
    fun requestIgnoreOptimizationsIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
}
