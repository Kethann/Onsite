package com.onsite.app.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class TrackingScheduleTest {
    private val utc = TimeZone.getTimeZone("UTC")

    /** 2026-11-30 is a Monday. */
    private fun at(dayOffset: Int, hour: Int, min: Int = 0): Long =
        Calendar.getInstance(utc).apply { clear(); set(2026, Calendar.NOVEMBER, 30 + dayOffset, hour, min) }.timeInMillis

    @Test fun alwaysIsAlwaysOn() {
        assertTrue(TrackingSchedule().isActive(at(0, 3), utc))
        assertTrue(TrackingSchedule().isActive(at(6, 23, 59), utc))
    }

    @Test fun hoursWindowAndDays() {
        val s = TrackingSchedule(TrackingSchedule.Mode.HOURS, days = TrackingSchedule.WEEKDAYS, startMin = 8 * 60, endMin = 18 * 60)
        assertTrue(s.isActive(at(0, 8), utc))
        assertTrue(s.isActive(at(0, 17, 59), utc))
        assertFalse(s.isActive(at(0, 18), utc))
        assertFalse(s.isActive(at(0, 7, 59), utc))
        assertFalse(s.isActive(at(5, 10), utc)) // Saturday
    }

    @Test fun overnightShiftSpansMidnight() {
        val s = TrackingSchedule(TrackingSchedule.Mode.HOURS, days = 1, startMin = 22 * 60, endMin = 6 * 60) // Monday night
        assertTrue(s.isActive(at(0, 23), utc))
        assertTrue(s.isActive(at(1, 5, 30), utc)) // Tuesday early morning still belongs to Monday's shift
        assertFalse(s.isActive(at(1, 6), utc))
        assertFalse(s.isActive(at(1, 23), utc))
    }

    @Test fun manualOnlyWhileTimerRuns() {
        val now = at(0, 12)
        val s = TrackingSchedule(TrackingSchedule.Mode.MANUAL)
        assertFalse(s.isActive(now, utc))
        assertTrue(s.copy(timerUntil = now + 3_600_000).isActive(now, utc))
        assertFalse(s.copy(timerUntil = now + 3_600_000).isActive(now + 3_600_001, utc))
    }

    @Test fun timerWorksInHoursModeToo() {
        val s = TrackingSchedule(TrackingSchedule.Mode.HOURS, startMin = 8 * 60, endMin = 18 * 60, timerUntil = at(0, 21))
        assertTrue(s.isActive(at(0, 20), utc))
        assertFalse(s.isActive(at(0, 22), utc))
    }

    @Test fun nextStart() {
        val s = TrackingSchedule(TrackingSchedule.Mode.HOURS, startMin = 8 * 60, endMin = 18 * 60)
        assertEquals(0L, s.msUntilActive(at(0, 9), utc))
        assertEquals(2 * 3_600_000L, s.msUntilActive(at(0, 6), utc))
        assertEquals(Long.MAX_VALUE, TrackingSchedule(TrackingSchedule.Mode.MANUAL).msUntilActive(at(0, 6), utc))
    }

    @Test fun validation() {
        assertEquals("Pick at least one day.", TrackingSchedule(TrackingSchedule.Mode.HOURS, days = 0).validationError())
        assertEquals(null, TrackingSchedule(TrackingSchedule.Mode.ALWAYS, days = 0).validationError())
        assertEquals(null, TrackingSchedule.fromMap(TrackingSchedule(TrackingSchedule.Mode.HOURS).toMap()).validationError())
    }

    private val hours = TrackingSchedule(TrackingSchedule.Mode.HOURS, days = TrackingSchedule.WEEKDAYS, startMin = 8 * 60, endMin = 18 * 60)

    @Test fun workerFollowingHours() {
        assertTrue(hours.isActiveFor(WorkerTracking.AUTO, at(0, 9), utc))
        assertFalse(hours.isActiveFor(WorkerTracking.AUTO, at(0, 20), utc))
        assertEquals(2 * 3_600_000L, hours.msUntilActiveFor(WorkerTracking.AUTO, at(0, 6), utc))
    }

    @Test fun workerAlwaysOnIgnoresHours() {
        assertTrue(hours.isActiveFor(WorkerTracking.ON, at(0, 20), utc))
        assertTrue(hours.isActiveFor(WorkerTracking.ON, at(5, 3), utc)) // Saturday night
        assertEquals(0L, hours.msUntilActiveFor(WorkerTracking.ON, at(0, 20), utc))
    }

    @Test fun workerSwitchedOffBeatsHoursAndTimer() {
        val withTimer = hours.copy(timerUntil = at(0, 12))
        assertFalse(withTimer.isActiveFor(WorkerTracking.OFF, at(0, 9), utc))
        assertFalse(TrackingSchedule().isActiveFor(WorkerTracking.OFF, at(0, 9), utc))
        assertEquals(Long.MAX_VALUE, hours.msUntilActiveFor(WorkerTracking.OFF, at(0, 6), utc))
    }

    @Test fun borderAlertsStopWhenSwitchedOff() {
        assertTrue(hours.borderAlertsFor(WorkerTracking.AUTO))
        assertFalse(hours.borderAlertsFor(WorkerTracking.OFF))
        assertFalse(hours.copy(borderAlerts = false).borderAlertsFor(WorkerTracking.AUTO))
    }

    @Test fun workerSettingParsing() {
        assertEquals(WorkerTracking.AUTO, WorkerTracking.from(null))
        assertEquals(WorkerTracking.AUTO, WorkerTracking.from("nonsense"))
        assertEquals(WorkerTracking.OFF, WorkerTracking.from("OFF"))
        assertEquals(WorkerTracking.ON, WorkerTracking.from("ON"))
    }
}
