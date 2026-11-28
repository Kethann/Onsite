package com.onsite.app.core

import java.util.Calendar

/** Shift hours as minutes after local midnight. Handles overnight shifts (e.g. 22:00–06:00). */
object ShiftWindow {
    /**
     * Shift hours are switched off for now: every site is tracked all day.
     * The per-site start/end values are still stored, so turning this back on
     * (and restoring the editor UI) brings shifts back without a data migration.
     */
    const val ENABLED = false

    /** Whether [timeMillis] counts as working time for a site. Always true while shifts are off. */
    fun siteActive(startMin: Int, endMin: Int, timeMillis: Long = System.currentTimeMillis()): Boolean =
        !ENABLED || isOnShift(startMin, endMin, timeMillis)

    fun contains(startMin: Int, endMin: Int, nowMin: Int): Boolean = when {
        startMin == endMin -> true // all day
        startMin < endMin -> nowMin in startMin until endMin
        else -> nowMin >= startMin || nowMin < endMin
    }

    fun minutesOfDay(timeMillis: Long): Int {
        val c = Calendar.getInstance().apply { timeInMillis = timeMillis }
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    fun isOnShift(startMin: Int, endMin: Int, timeMillis: Long = System.currentTimeMillis()): Boolean =
        contains(startMin, endMin, minutesOfDay(timeMillis))

    fun format(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

    fun formatRange(startMin: Int, endMin: Int): String =
        if (startMin == endMin) "All day" else "${format(startMin)}–${format(endMin)}"
}
