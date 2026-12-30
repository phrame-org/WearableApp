package org.phrame.promop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DayWindowTest {
    private val all = DayWindow(0.0, 80.0)

    @Test fun pinchKeepsTheAnchoredDateInPlace() {
        assertEquals(DayWindow(10.0, 50.0), all.zoom(2.0, 0.25, all))
    }

    @Test fun pinchStopsAtAWeekAndAtAllTheData() {
        assertEquals(DayWindow(73.0, 80.0), all.zoom(100.0, 1.0, all))
        assertNull(DayWindow(10.0, 50.0).zoom(0.1, 0.5, all))
    }

    @Test fun dragMovesAlongAndStopsAtTheEnds() {
        val some = DayWindow(20.0, 40.0)
        assertEquals(DayWindow(10.0, 30.0), some.pan(0.5, all))
        assertEquals(DayWindow(0.0, 20.0), some.pan(10.0, all))
        assertEquals(DayWindow(60.0, 80.0), some.pan(-10.0, all))
    }

    @Test fun aShortHistoryIsNeverZoomed() {
        val few = DayWindow(0.0, 3.0)
        assertNull(few.zoom(4.0, 0.5, few))
    }
}
