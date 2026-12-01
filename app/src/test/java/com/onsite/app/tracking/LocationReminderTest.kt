package com.onsite.app.tracking

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocationReminderTest {
    @Test fun repeatedDisabledChecksKeepOriginalDeadlineAndOnlyRemindOnce() = runTest {
        var shown = 0
        val reminder = LocationReminder(this, { true }, { shown++ }, {})
        reminder.update(false)
        advanceTimeBy(30_000)
        reminder.update(false)
        advanceTimeBy(29_999)
        runCurrent()
        assertEquals(0, shown)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, shown)
        reminder.update(false)
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(1, shown)
    }

    @Test fun restoringLocationCancelsPendingReminderAndAllowsNextEpisode() = runTest {
        var shown = 0
        var cleared = 0
        val reminder = LocationReminder(this, { true }, { shown++ }, { cleared++ })
        reminder.update(false)
        advanceTimeBy(30_000)
        reminder.update(true)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(0, shown)
        assertEquals(1, cleared)
        reminder.update(false)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, shown)
        reminder.update(true)
        assertEquals(2, cleared)
    }

    @Test fun rechecksLocationAndPairingBeforeShowing() = runTest {
        var needed = true
        var shown = 0
        val reminder = LocationReminder(this, { needed }, { shown++ }, {})
        reminder.update(false)
        advanceTimeBy(30_000)
        needed = false
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(0, shown)
    }

    @Test fun stoppingTrackingCancelsPendingAndClearsVisibleReminder() = runTest {
        var shown = 0
        var cleared = 0
        val reminder = LocationReminder(this, { true }, { shown++ }, { cleared++ })
        reminder.update(false)
        advanceTimeBy(30_000)
        reminder.stop()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(0, shown)
        assertEquals(1, cleared)
    }
}
