package com.onsite.app.core

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Role { OWNER, WORKER }

/**
 * All locally cached identity/pairing/PIN state, encrypted at rest with a
 * Keystore-backed AES-256 key. Survives reboots, so the tracking service can
 * restart without re-pairing or any network round trip.
 */
class SecurePrefs(context: Context) {

    private val prefs: SharedPreferences = open(context.applicationContext)

    private val _changes = MutableStateFlow(0)
    /** Bumped on every write so Compose can re-read derived state. */
    val changes: StateFlow<Int> = _changes

    private fun bump() { _changes.value++ }

    // ---- role & mode ----
    var role: Role?
        get() = prefs.getString(K_ROLE, null)?.let { runCatching { Role.valueOf(it) }.getOrNull() }
        set(v) { prefs.edit { putString(K_ROLE, v?.name) }; bump() }

    var demoMode: Boolean
        get() = prefs.getBoolean(K_DEMO, false)
        set(v) { prefs.edit { putBoolean(K_DEMO, v) }; bump() }

    // ---- worker consent & pairing ----
    var consentAcceptedAt: Long
        get() = prefs.getLong(K_CONSENT, 0L)
        set(v) { prefs.edit { putLong(K_CONSENT, v) }; bump() }

    var ownerId: String?
        get() = prefs.getString(K_OWNER_ID, null)
        set(v) { prefs.edit { putString(K_OWNER_ID, v) }; bump() }

    var workerId: String?
        get() = prefs.getString(K_WORKER_ID, null)
        set(v) { prefs.edit { putString(K_WORKER_ID, v) }; bump() }

    var workerName: String?
        get() = prefs.getString(K_WORKER_NAME, null)
        set(v) { prefs.edit { putString(K_WORKER_NAME, v) }; bump() }

    var siteId: String?
        get() = prefs.getString(K_SITE_ID, null)
        set(v) { prefs.edit { putString(K_SITE_ID, v) }; bump() }

    var deviceUid: String?
        get() = prefs.getString(K_DEVICE_UID, null)
        set(v) { prefs.edit { putString(K_DEVICE_UID, v) }; bump() }

    /** Owner's phone number for the critical-alert SMS fallback. */
    var smsNumber: String?
        get() = prefs.getString(K_SMS, null)
        set(v) { prefs.edit { putString(K_SMS, v) }; bump() }

    var offlineThresholdMin: Int
        get() = prefs.getInt(K_OFFLINE_MIN, DEFAULT_OFFLINE_MIN)
        set(v) { prefs.edit { putInt(K_OFFLINE_MIN, v) }; bump() }

    var setupComplete: Boolean
        get() = prefs.getBoolean(K_SETUP_DONE, false)
        set(v) { prefs.edit { putBoolean(K_SETUP_DONE, v) }; bump() }

    /** Set by the server pull when the supervisor removed this worker. */
    var unpairedRemotely: Boolean
        get() = prefs.getBoolean(K_UNPAIRED, false)
        set(v) { prefs.edit { putBoolean(K_UNPAIRED, v) }; bump() }

    val isPaired: Boolean get() = workerId != null && ownerId != null

    // ---- PIN (hash + salt only) ----
    val hasPin: Boolean get() = prefs.getString(K_PIN_HASH, null) != null

    fun setPin(pin: String) {
        require(PinHasher.isValidPin(pin))
        val h = PinHasher.create(pin)
        prefs.edit { putString(K_PIN_SALT, h.saltHex); putString(K_PIN_HASH, h.hashHex); putInt(K_PIN_FAILS, 0) }
        bump()
    }

    sealed interface PinResult {
        data object Ok : PinResult
        data class Wrong(val attemptsLeft: Int) : PinResult
        data class LockedOut(val untilMillis: Long) : PinResult
    }

    /** Verifies a PIN with a lockout after [MAX_PIN_ATTEMPTS] failures. */
    fun checkPin(pin: String, now: Long = System.currentTimeMillis()): PinResult {
        val lockedUntil = prefs.getLong(K_PIN_LOCK, 0L)
        if (now < lockedUntil) return PinResult.LockedOut(lockedUntil)
        val salt = prefs.getString(K_PIN_SALT, null)
        val hash = prefs.getString(K_PIN_HASH, null)
        if (salt != null && hash != null && PinHasher.verify(pin, salt, hash)) {
            prefs.edit { putInt(K_PIN_FAILS, 0); putLong(K_PIN_LOCK, 0L) }
            return PinResult.Ok
        }
        val fails = prefs.getInt(K_PIN_FAILS, 0) + 1
        return if (fails >= MAX_PIN_ATTEMPTS) {
            val until = now + PIN_LOCKOUT_MS
            prefs.edit { putInt(K_PIN_FAILS, 0); putLong(K_PIN_LOCK, until) }
            PinResult.LockedOut(until)
        } else {
            prefs.edit { putInt(K_PIN_FAILS, fails) }
            PinResult.Wrong(MAX_PIN_ATTEMPTS - fails)
        }
    }

    /** Set right before an authorised admin removal so it is not reported as tampering. */
    var adminRemovalAuthorized: Boolean
        get() = prefs.getBoolean(K_ADMIN_OK, false)
        set(v) { prefs.edit(commit = true) { putBoolean(K_ADMIN_OK, v) } }

    // ---- tracking state (alert de-duplication) ----
    var lastSampleAt: Long
        get() = prefs.getLong(K_LAST_SAMPLE, 0L)
        set(v) = prefs.edit { putLong(K_LAST_SAMPLE, v) }

    /** Newest owner "live location" request this phone has already acted on. */
    var lastLocateHandledAt: Long
        get() = prefs.getLong("locate_handled_at", 0L)
        set(v) = prefs.edit { putLong("locate_handled_at", v) }

    var lastZoneStatus: String?
        get() = prefs.getString(K_LAST_ZONE, null)
        set(v) = prefs.edit { putString(K_LAST_ZONE, v) }

    /** Last layer (1–4) the worker was in, 0 = unknown. Only used for sites with L2/L3. */
    var lastLayer: Int
        get() = prefs.getInt(K_LAST_LAYER, 0)
        set(v) = prefs.edit { putInt(K_LAST_LAYER, v) }

    var lastLocationEnabled: Boolean
        get() = prefs.getBoolean(K_LAST_GPS, true)
        set(v) = prefs.edit { putBoolean(K_LAST_GPS, v) }

    /** Since when the phone has been unable to get any location (0 = it can). */
    var noFixSince: Long
        get() = prefs.getLong(K_NOFIX_SINCE, 0L)
        set(v) = prefs.edit { putLong(K_NOFIX_SINCE, v) }
    /** The owner's tracking hours (see [com.onsite.app.schedule.TrackingSchedule]); the default is "all day, every day". */
    var schedule: com.onsite.app.schedule.TrackingSchedule
        get() = com.onsite.app.schedule.TrackingSchedule(
            mode = runCatching { com.onsite.app.schedule.TrackingSchedule.Mode.valueOf(prefs.getString(K_SCH_MODE, "") ?: "") }
                .getOrDefault(com.onsite.app.schedule.TrackingSchedule.Mode.ALWAYS),
            days = prefs.getInt(K_SCH_DAYS, com.onsite.app.schedule.TrackingSchedule.ALL_DAYS),
            startMin = prefs.getInt(K_SCH_START, 8 * 60),
            endMin = prefs.getInt(K_SCH_END, 18 * 60),
            timerUntil = prefs.getLong(K_SCH_TIMER, 0L),
            borderAlerts = prefs.getBoolean(K_SCH_BORDER, true),
        )
        set(v) = prefs.edit {
            putString(K_SCH_MODE, v.mode.name); putInt(K_SCH_DAYS, v.days); putInt(K_SCH_START, v.startMin)
            putInt(K_SCH_END, v.endMin); putLong(K_SCH_TIMER, v.timerUntil); putBoolean(K_SCH_BORDER, v.borderAlerts)
        }

    var noFixAlerted: Boolean
        get() = prefs.getBoolean(K_NOFIX_ALERTED, false)
        set(v) = prefs.edit { putBoolean(K_NOFIX_ALERTED, v) }
    var lastFixMock: Boolean
        get() = prefs.getBoolean(K_FIX_MOCK, false)
        set(v) = prefs.edit { putBoolean(K_FIX_MOCK, v) }

    /** Owner: "workerId:lastUpdate" pairs already reported as silent, so each silence is reported once. */
    var silentAlerted: Set<String>
        get() = prefs.getStringSet(K_SILENT, emptySet()) ?: emptySet()
        set(v) = prefs.edit { putStringSet(K_SILENT, v.toList().takeLast(300).toSet()) }

    /** Worker phone: the owner's switch for this worker (follow hours / always on / off). */
    var workerTracking: com.onsite.app.schedule.WorkerTracking
        get() = com.onsite.app.schedule.WorkerTracking.from(prefs.getString(K_WORKER_TRACKING, null))
        set(v) = prefs.edit { putString(K_WORKER_TRACKING, v.name) }

    /** Worker phone: is tracking on at [now] (team hours + this worker's switch)? */
    fun trackingActive(now: Long): Boolean = schedule.isActiveFor(workerTracking, now)

    /** Until when the owner has asked to follow this phone live (a fix about every 30 s). */
    var liveUntil: Long
        get() = prefs.getLong(K_LIVE_UNTIL, 0L)
        set(v) = prefs.edit { putLong(K_LIVE_UNTIL, v) }

    /** Live reporting because the worker is near / at the site border (separate from the owner's "follow live"). */
    var borderLiveUntil: Long
        get() = prefs.getLong(K_BORDER_LIVE, 0L)
        set(v) = prefs.edit { putLong(K_BORDER_LIVE, v) }

    /** Owner asked this phone to show the update pop-up (server time) / the last ask we already acted on. */
    var updatePushAt: Long
        get() = prefs.getLong(K_UPDATE_PUSH, 0L)
        set(v) = prefs.edit { putLong(K_UPDATE_PUSH, v) }
    var updatePushHandledAt: Long
        get() = prefs.getLong(K_UPDATE_PUSH_DONE, 0L)
        set(v) = prefs.edit { putLong(K_UPDATE_PUSH_DONE, v) }

    /** Ids of alerts already shown to the owner (survives restarts), so nothing is shown twice and nothing is missed. */
    var deliveredAlertIds: Set<String>
        get() = prefs.getStringSet(K_DELIVERED, emptySet()) ?: emptySet()
        set(v) = prefs.edit { putStringSet(K_DELIVERED, v.toList().takeLast(400).toSet()) }

    /** Alerts the owner removed; kept so a slow server copy never brings them back. */
    var dismissedAlertIds: Set<String>
        get() = prefs.getStringSet(K_DISMISSED, emptySet()) ?: emptySet()
        set(v) = prefs.edit { putStringSet(K_DISMISSED, v.toList().takeLast(800).toSet()) }

    /** A zone/layer change seen once on a less precise fix, waiting for the next fix to agree before an alert. */
    var pendingState: String
        get() = prefs.getString(K_PENDING_STATE, "") ?: ""
        set(v) = prefs.edit { putString(K_PENDING_STATE, v) }
    var pendingStateAt: Long
        get() = prefs.getLong(K_PENDING_AT, 0L)
        set(v) = prefs.edit { putLong(K_PENDING_AT, v) }

    /** The one-page "allow everything" screen has been shown (so optional leftovers don't keep asking). */
    var permissionsPageSeen: Boolean
        get() = prefs.getBoolean(K_PERMS_SEEN, false)
        set(v) { prefs.edit { putBoolean(K_PERMS_SEEN, v) }; bump() }
    var ownerPermissionsSeen: Boolean
        get() = prefs.getBoolean(K_OWNER_PERMS_SEEN, false)
        set(v) { prefs.edit { putBoolean(K_OWNER_PERMS_SEEN, v) }; bump() }

    var lastUpdatesOk: Boolean
        get() = prefs.getBoolean(K_LAST_UPDATES, true)
        set(v) = prefs.edit { putBoolean(K_LAST_UPDATES, v) }

    var lastBatteryExempt: Boolean
        get() = prefs.getBoolean(K_LAST_BATT_EXEMPT, true)
        set(v) = prefs.edit { putBoolean(K_LAST_BATT_EXEMPT, v) }

    var lastPermissionOk: Boolean
        get() = prefs.getBoolean(K_LAST_PERM, true)
        set(v) = prefs.edit { putBoolean(K_LAST_PERM, v) }

    /** Lowest battery threshold already alerted (100 = none) — reset when charging. */
    var batteryAlertLevel: Int
        get() = prefs.getInt(K_BATT_ALERT, 100)
        set(v) = prefs.edit { putInt(K_BATT_ALERT, v) }

    var offlineSince: Long
        get() = prefs.getLong(K_OFFLINE_SINCE, 0L)
        set(v) = prefs.edit { putLong(K_OFFLINE_SINCE, v) }

    var offlineAlerted: Boolean
        get() = prefs.getBoolean(K_OFFLINE_ALERTED, false)
        set(v) = prefs.edit { putBoolean(K_OFFLINE_ALERTED, v) }

    var lastShutdownAt: Long
        get() = prefs.getLong(K_SHUTDOWN_AT, 0L)
        set(v) = prefs.edit(commit = true) { putLong(K_SHUTDOWN_AT, v) }

    var lastSyncAt: Long
        get() = prefs.getLong(K_LAST_SYNC, 0L)
        set(v) { prefs.edit { putLong(K_LAST_SYNC, v) }; bump() }

    fun lastSmsAt(type: String): Long = prefs.getLong("$K_SMS_AT$type", 0L)
    fun setLastSmsAt(type: String, at: Long) = prefs.edit { putLong("$K_SMS_AT$type", at) }

    // ---- owner side ----
    /** Last owner email, pre-filled on the sign-in screen (never the password). */
    var lastOwnerEmail: String?
        get() = prefs.getString(K_LAST_EMAIL, null)
        set(v) = prefs.edit { putString(K_LAST_EMAIL, v) }

    /** Owner access code for this account (encrypted at rest), shown in Settings. */
    var ownerAccessCode: String?
        get() = prefs.getString(K_OWNER_CODE, null)
        set(v) = prefs.edit { putString(K_OWNER_CODE, v) }

    /** Worker code typed on the start screen, used to pre-fill the pairing step. */
    var pendingPairCode: String?
        get() = prefs.getString(K_PENDING_PAIR, null)
        set(v) = prefs.edit { putString(K_PENDING_PAIR, v) }

    /** Owner: keep a background listener running so alert popups arrive within seconds. */
    var ownerLiveAlerts: Boolean
        get() = prefs.getBoolean(K_OWNER_LIVE_ALERTS, true)
        set(v) = prefs.edit { putBoolean(K_OWNER_LIVE_ALERTS, v) }

    var ownerLastNotifiedAlertAt: Long
        get() = prefs.getLong(K_OWNER_NOTIFIED, 0L)
        set(v) = prefs.edit { putLong(K_OWNER_NOTIFIED, v) }

    var dismissedUpdateVersion: Int
        get() = prefs.getInt(K_DISMISSED_UPDATE, 0)
        set(v) = prefs.edit { putInt(K_DISMISSED_UPDATE, v) }

    /** Last background self-update attempt (version + time): stops a failing install re-downloading every 15 min. */
    var updateAttemptVersion: Int
        get() = prefs.getInt(K_UPDATE_TRY_V, 0)
        set(v) = prefs.edit { putInt(K_UPDATE_TRY_V, v) }
    var updateAttemptAt: Long
        get() = prefs.getLong(K_UPDATE_TRY_AT, 0L)
        set(v) = prefs.edit { putLong(K_UPDATE_TRY_AT, v) }

    /** Wipes pairing + tracking state (used by authorised unpair). Keeps nothing. */
    fun clearAll() {
        prefs.edit(commit = true) { clear() }
        bump()
    }

    companion object {
        const val DEFAULT_OFFLINE_MIN = 30
        const val MAX_PIN_ATTEMPTS = 5
        const val PIN_LOCKOUT_MS = 5 * 60_000L

        private const val FILE = "onsite_secure_prefs"
        private const val K_ROLE = "role"
        private const val K_DEMO = "demo"
        private const val K_CONSENT = "consent_at"
        private const val K_OWNER_ID = "owner_id"
        private const val K_WORKER_ID = "worker_id"
        private const val K_WORKER_NAME = "worker_name"
        private const val K_SITE_ID = "site_id"
        private const val K_DEVICE_UID = "device_uid"
        private const val K_SMS = "sms_number"
        private const val K_OFFLINE_MIN = "offline_min"
        private const val K_SETUP_DONE = "setup_done"
        private const val K_UNPAIRED = "unpaired_remotely"
        private const val K_PIN_SALT = "pin_salt"
        private const val K_PIN_HASH = "pin_hash"
        private const val K_PIN_FAILS = "pin_fails"
        private const val K_PIN_LOCK = "pin_lock_until"
        private const val K_ADMIN_OK = "admin_removal_ok"
        private const val K_LAST_SAMPLE = "last_sample_at"
        private const val K_LAST_ZONE = "last_zone"
        private const val K_LAST_LAYER = "last_layer"
        private const val K_OWNER_LIVE_ALERTS = "owner_live_alerts"
        private const val K_OWNER_CODE = "owner_access_code"
        private const val K_LAST_EMAIL = "last_owner_email"
        private const val K_PENDING_PAIR = "pending_pair_code"
        private const val K_LAST_GPS = "last_gps_on"
        private const val K_LAST_PERM = "last_perm_ok"
        private const val K_BATT_ALERT = "battery_alert_level"
        private const val K_OFFLINE_SINCE = "offline_since"
        private const val K_OFFLINE_ALERTED = "offline_alerted"
        private const val K_SHUTDOWN_AT = "shutdown_at"
        private const val K_LAST_SYNC = "last_sync_at"
        private const val K_SMS_AT = "sms_at_"
        private const val K_OWNER_NOTIFIED = "owner_notified_at"
        private const val K_NOFIX_SINCE = "nofix_since"
        private const val K_NOFIX_ALERTED = "nofix_alerted"
        private const val K_FIX_MOCK = "fix_mock"
        private const val K_SILENT = "silent_alerted"
        private const val K_LIVE_UNTIL = "live_until"
        private const val K_BORDER_LIVE = "border_live_until"
        private const val K_UPDATE_PUSH = "update_push_at"
        private const val K_UPDATE_PUSH_DONE = "update_push_done"
        private const val K_SCH_MODE = "sch_mode"
        private const val K_SCH_DAYS = "sch_days"
        private const val K_SCH_START = "sch_start"
        private const val K_SCH_END = "sch_end"
        private const val K_SCH_TIMER = "sch_timer"
        private const val K_SCH_BORDER = "sch_border"
        private const val K_WORKER_TRACKING = "worker_tracking"
        private const val K_DELIVERED = "delivered_alert_ids"
        private const val K_DISMISSED = "dismissed_alert_ids"
        private const val K_PENDING_STATE = "pending_state"
        private const val K_PENDING_AT = "pending_state_at"
        private const val K_PERMS_SEEN = "perms_page_seen"
        private const val K_OWNER_PERMS_SEEN = "owner_perms_page_seen_v2" // v2: the page now also asks to read location texts
        private const val K_LAST_UPDATES = "last_updates_ok"
        private const val K_LAST_BATT_EXEMPT = "last_batt_exempt"
        private const val K_DISMISSED_UPDATE = "dismissed_update"
        private const val K_UPDATE_TRY_V = "update_try_version"
        private const val K_UPDATE_TRY_AT = "update_try_at"

        private fun open(context: Context): SharedPreferences {
            fun create(): SharedPreferences {
                val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
                return EncryptedSharedPreferences.create(
                    context, FILE, key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }
            return try {
                create()
            } catch (e: Exception) {
                // Keystore key lost (e.g. after a backup restore): the encrypted
                // file is unreadable, so start fresh rather than crash-looping.
                Log.e("OnSite", "Encrypted prefs unreadable, resetting", e)
                if (android.os.Build.VERSION.SDK_INT >= 24) context.deleteSharedPreferences(FILE)
                else java.io.File(context.applicationInfo.dataDir, "shared_prefs/$FILE.xml").delete()
                create()
            }
        }
    }
}
