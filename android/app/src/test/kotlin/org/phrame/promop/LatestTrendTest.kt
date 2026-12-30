package org.phrame.promop

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class LatestTrendTest {
    private val today = LocalDate.parse("2026-12-14")
    private fun m(field: String, vararg values: Double) = Metric(field, 1.0, null,
        values.mapIndexed { i, v -> Day(LocalDate.parse("2026-12-10").plusDays(i.toLong()), v, true) })

    @Test fun aJumpInStepsIsGoodAndADropInDeepSleepIsBad() {
        assertEquals(Trend.GOOD, m("median_daily_steps_30d", 100.0, 100.0, 100.0, 150.0).trend(today))
        assertEquals(Trend.BAD, m("deep_sleep_hours_avg_30d", 2.0, 2.0, 2.0, 1.5).trend(today))
        assertEquals(Trend.BAD, m("resting_heart_rate_avg_30d", 60.0, 60.0, 60.0, 70.0).trend(today))
    }

    @Test fun smallChangesAndUndirectedMetricsAreNeutral() {
        assertEquals(Trend.NEUTRAL, m("median_daily_steps_30d", 100.0, 100.0, 100.0, 110.0).trend(today))
        assertEquals(Trend.NEUTRAL, m("body_mass_avg_30d", 70.0, 70.0, 70.0, 90.0).trend(today))
        assertEquals(Trend.NEUTRAL, m("median_daily_steps_30d", 100.0, 100.0, 150.0).trend(today))
    }

    @Test fun theArrowFollowsTheValueWhetherOrNotItIsGoodNews() {
        assertEquals(Movement.UP, m("body_mass_avg_30d", 70.0, 70.0, 70.0, 90.0).movement(today))
        assertEquals(Movement.DOWN, m("resting_heart_rate_avg_30d", 60.0, 60.0, 60.0, 50.0).movement(today))
        assertEquals(Movement.FLAT, m("median_daily_steps_30d", 100.0, 100.0, 100.0, 110.0).movement(today))
        assertEquals(Movement.FLAT, m("skin_temp_deviation_avg_30d", 0.0, 0.0, 0.0, 0.1).movement(today))
        assertEquals(null, m("median_daily_steps_30d", 100.0, 100.0, 150.0).movement(today))
    }

    @Test fun todaysSleepIsLastNightAndIsUsed() {
        for (field in listOf("deep_sleep_hours_avg_30d", "awake_hours_avg_30d")) {
            val metric = m(field, 2.0, 2.0, 2.0, 2.0, 1.0)
            assertEquals(1.0, metric.latestDay(today)!!.value, 0.0)
        }
        assertEquals(Trend.BAD, m("deep_sleep_hours_avg_30d", 2.0, 2.0, 2.0, 2.0, 1.0).trend(today))
    }

    @Test fun todaysWeighInIsUsed() {
        val metric = m("body_mass_avg_30d", 70.0, 70.0, 70.0, 70.0, 90.0)
        assertEquals(90.0, metric.latestDay(today)!!.value, 0.0)
        assertEquals(Movement.UP, metric.movement(today))
    }

    @Test fun todayIsLeftOut() {
        val metric = m("median_daily_steps_30d", 100.0, 100.0, 100.0, 150.0, 5.0)
        assertEquals(150.0, metric.latestDay(today)!!.value, 0.0)
        assertEquals(Trend.GOOD, metric.trend(today))
    }
}
