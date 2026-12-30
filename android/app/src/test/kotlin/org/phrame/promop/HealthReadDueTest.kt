package org.phrame.promop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthReadDueTest {
    @Test fun dueAtFirstAndAfterFiveMinutes() {
        assertTrue(healthReadDue(0L, 1_000L))
        assertFalse(healthReadDue(1_000L, 200_000L))
        assertTrue(healthReadDue(1_000L, 301_000L))
    }
}
