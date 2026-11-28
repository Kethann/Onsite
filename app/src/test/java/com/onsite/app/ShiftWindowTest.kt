package com.onsite.app

import com.onsite.app.core.ShiftWindow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShiftWindowTest {
    @Test fun dayShift() {
        assertTrue(ShiftWindow.contains(8 * 60, 17 * 60, 9 * 60))
        assertTrue(ShiftWindow.contains(8 * 60, 17 * 60, 8 * 60))
        assertFalse(ShiftWindow.contains(8 * 60, 17 * 60, 17 * 60))
        assertFalse(ShiftWindow.contains(8 * 60, 17 * 60, 7 * 60 + 59))
    }

    @Test fun overnightShift() {
        assertTrue(ShiftWindow.contains(22 * 60, 6 * 60, 23 * 60))
        assertTrue(ShiftWindow.contains(22 * 60, 6 * 60, 2 * 60))
        assertFalse(ShiftWindow.contains(22 * 60, 6 * 60, 12 * 60))
    }

    @Test fun allDay() {
        assertTrue(ShiftWindow.contains(0, 0, 13 * 60))
    }
}
