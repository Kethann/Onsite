package com.onsite.app.schedule

import java.util.Calendar

/**
 * When the workers' phones should track. One setting for the whole team, edited by the owner.
 *
 *  - [Mode.ALWAYS]  every hour of every day (the default, same as before this feature existed)
 *  - [Mode.HOURS]   only between [startMin] and [endMin] on the chosen [days]
 *  - [Mode.MANUAL]  only while the owner has pressed "Track now" ([timerUntil] in the future)
 *
 * "Track now" ([timerUntil]) works in every mode. Outside tracking time a phone sends nothing regular; it only
 * reports a border crossing (if [borderAlerts] is on), so the free Firebase quota is saved.
 * Pure Kotlin so it is unit-tested.
 */
data class TrackingSchedule(
    val mode: Mode = Mode.ALWAYS,
    /** Bit 0 = Monday … bit 6 = Sunday. */
    val days: Int = ALL_DAYS,
    val startMin: Int = 8 * 60,
    val endMin: Int = 18 * 60,
    val timerUntil: Long = 0L,
    val borderAlerts: Boolean = true,
) {
    enum class Mode { ALWAYS, HOURS, MANUAL }

    /** Is tracking on at [now]? */
    fun isActive(now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Boolean {
        if (now < timerUntil) return true
        return when (mode) {
            Mode.ALWAYS -> true
            Mode.MANUAL -> false
            Mode.HOURS -> inWindow(now, zone)
        }
    }

    private fun inWindow(now: Long, zone: java.util.TimeZone): Boolean {
        if (days == 0 || startMin == endMin) return false
        val c = Calendar.getInstance(zone).apply { timeInMillis = now }
        val today = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Calendar: Sunday = 1 → Monday = 0
        val yesterday = (today + 6) % 7
        val t = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        fun on(d: Int) = days and (1 shl d) != 0
        return if (startMin < endMin) on(today) && t in startMin until endMin
        else (on(today) && t >= startMin) || (on(yesterday) && t < endMin) // overnight shift
    }

    /** Milliseconds until tracking next switches on (0 if it is on now, [Long.MAX_VALUE] if it never will on its own). */
    fun msUntilActive(now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long {
        if (isActive(now, zone)) return 0L
        if (mode != Mode.HOURS || days == 0 || startMin == endMin) return Long.MAX_VALUE
        var t = now - now % 60_000L + 60_000L
        val limit = now + 8L * 24 * 60 * 60_000L
        while (t <= limit) { // minute steps over at most a week: cheap, and runs only when scheduling an alarm
            if (isActive(t, zone)) return t - now
            t += 60_000L
        }
        return Long.MAX_VALUE
    }

    /** Is tracking on at [now] for one worker, given the owner's per-worker [setting]? */
    fun isActiveFor(setting: WorkerTracking, now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Boolean =
        when (setting) {
            WorkerTracking.ON -> true
            WorkerTracking.OFF -> false
            WorkerTracking.AUTO -> isActive(now, zone)
        }

    /** [msUntilActive] for one worker: never on its own while switched off, always now while switched on. */
    fun msUntilActiveFor(setting: WorkerTracking, now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long =
        when (setting) {
            WorkerTracking.ON -> 0L
            WorkerTracking.OFF -> Long.MAX_VALUE
            WorkerTracking.AUTO -> msUntilActive(now, zone)
        }

    /** Does a border crossing still send an alert while this worker isn't tracked? Never when switched off. */
    fun borderAlertsFor(setting: WorkerTracking): Boolean = setting != WorkerTracking.OFF && borderAlerts

    fun validationError(): String? = when {
        mode != Mode.HOURS -> null
        days == 0 -> "Pick at least one day."
        startMin == endMin -> "Start and end time can't be the same."
        else -> null
    }

    fun toMap(now: Long = System.currentTimeMillis()): Map<String, Any> = mapOf(
        "mode" to mode.name, "days" to days, "startMin" to startMin, "endMin" to endMin,
        "timerUntil" to timerUntil, "borderAlerts" to borderAlerts, "updatedAt" to now,
    )

    /** One short line for cards: "All day, every day", "08:00–18:00 · Mon–Sat". */
    fun summary(now: Long = System.currentTimeMillis()): String {
        val timer = if (now < timerUntil) " · tracking now until ${fmt(minuteOfDay(timerUntil))}" else ""
        return when (mode) {
            Mode.ALWAYS -> "All day, every day"
            Mode.MANUAL -> "Only when you tap \"Track now\""
            Mode.HOURS -> "${fmt(startMin)}–${fmt(endMin)} · ${daysText()}"
        } + timer
    }

    fun daysText(): String = when {
        days == ALL_DAYS -> "every day"
        days == WEEKDAYS -> "Mon–Fri"
        days == (WEEKDAYS or 32) -> "Mon–Sat"
        else -> DAY_NAMES.filterIndexed { i, _ -> days and (1 shl i) != 0 }.joinToString(", ")
    }

    companion object {
        const val ALL_DAYS = 127
        const val WEEKDAYS = 31
        val DAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

        fun fmt(min: Int) = "%02d:%02d".format(min / 60, min % 60)

        private fun minuteOfDay(t: Long): Int =
            Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }

        fun fromMap(m: Map<String, Any?>?): TrackingSchedule {
            if (m == null) return TrackingSchedule()
            val mode = (m["mode"] as? String)?.let { runCatching { Mode.valueOf(it) }.getOrNull() } ?: Mode.ALWAYS
            fun int(k: String, d: Int) = (m[k] as? Number)?.toInt() ?: d
            return TrackingSchedule(
                mode = mode,
                days = int("days", ALL_DAYS).coerceIn(0, ALL_DAYS),
                startMin = int("startMin", 8 * 60).coerceIn(0, 1439),
                endMin = int("endMin", 18 * 60).coerceIn(0, 1439),
                timerUntil = (m["timerUntil"] as? Number)?.toLong() ?: 0L,
                borderAlerts = m["borderAlerts"] as? Boolean ?: true,
            )
        }
    }
}

/**
 * The owner's switch for ONE worker, on top of the team's tracking hours:
 *  - [AUTO] follow the team's tracking hours (the default)
 *  - [ON]   track all the time, whatever the hours say
 *  - [OFF]  no tracking and no border alerts until switched back ("Locate now" and "Follow live" still work,
 *           because the owner asks for those on purpose)
 * Stored as the "tracking" field of the worker's Firestore document.
 */
enum class WorkerTracking(val label: String, val hint: String) {
    AUTO("By hours", "Tracked during your tracking hours"),
    ON("Always", "Tracked all day, every day"),
    OFF("Off", "Not tracked, no border alerts");

    companion object {
        fun from(raw: String?): WorkerTracking = entries.firstOrNull { it.name == raw } ?: AUTO
    }
}
