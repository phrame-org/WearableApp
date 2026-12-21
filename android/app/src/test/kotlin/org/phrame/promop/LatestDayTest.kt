package org.phrame.promop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class LatestDayTest {
    private val today = LocalDate.parse("2026-12-19")
    private fun m(vararg d: Triple<String, Double, Boolean>) =
        Metric("steps", 100.0, null, d.map { Day(LocalDate.parse(it.first), it.second, it.third) })

    @Test fun latestIsTheNewestDayTheFigureCovers() {
        val metric = m(Triple("2026-12-16", 5.0, true), Triple("2026-12-18", 7.0, true), Triple("2026-12-17", 6.0, true))
        assertEquals(7.0, metric.latestDay()!!.value, 0.0)
    }

    @Test fun aDayOutsideTheWindowIsOnlyUsedWhenNothingIsInIt() {
        assertEquals(5.0, m(Triple("2026-12-16", 5.0, true), Triple("2026-12-19", 1.0, false)).latestDay()!!.value, 0.0)
        assertEquals(1.0, m(Triple("2026-12-19", 1.0, false)).latestDay()!!.value, 0.0)
    }

    @Test fun noDaysMeansNoLatest() = assertNull(m().latestDay())

    @Test fun labelsTodayYesterdayAndOlderDays() {
        assertEquals("Today", dayLabel(today, today))
        assertEquals("Yesterday", dayLabel(today.minusDays(1), today))
        assertEquals(true, dayLabel(today.minusDays(5), today).contains("14"))
    }

    @Test fun theDetailReadsTheAggregateWindowAndStandardCode() {
        val body = """{"metrics":[{"field":"f","value":5.0,"aggregate":"Median of daily steps",
            "window":{"start":"2026-11-20","end":"2026-12-18"},"standard_code":{"system":"LOINC","code":"55423-8"},
            "days":[{"date":"2026-12-18","value":7.0,"in_window":true}],"sources":[]},
            {"field":"g","value":null,"days":[],"sources":[]}]}"""
        val m = Summary.parse(body)!!.metrics
        assertEquals("Median of daily steps", m.getValue("f").aggregate)
        assertEquals(LocalDate.parse("2026-12-18"), m.getValue("f").windowEnd)
        assertEquals("55423-8", m.getValue("f").standardCode!!.code)
        assertNull(m.getValue("g").standardCode)
        assertNull(m.getValue("g").aggregate)
    }

    @Test fun totalEnergyAndSleepEfficiencyShowOnlyWithData() {
        val sleep = SECTIONS.first { it.key == "sleep" }
        val activity = SECTIONS.first { it.key == "activity" }
        assertEquals(false, sleep.shownSpecs(emptyMap()).any { it.field == "sleep_efficiency_pct_avg_30d" })
        assertEquals(false, activity.shownSpecs(emptyMap()).any { it.field == "total_energy_per_day_30d" })
        val total = Metric("total_energy_per_day_30d", 2350.0, null, emptyList())
        assertEquals(true, activity.shownSpecs(mapOf("total_energy_per_day_30d" to total))
            .any { it.field == "total_energy_per_day_30d" })
        val efficiency = Metric("sleep_efficiency_pct_avg_30d", 91.0, null, emptyList())
        assertEquals(true, sleep.shownSpecs(mapOf("sleep_efficiency_pct_avg_30d" to efficiency))
            .any { it.field == "sleep_efficiency_pct_avg_30d" })
    }

    @Test fun hrvSdnnIsLeftOutWithoutDataAndWorkoutMinutesFollowSteps() {
        val heart = SECTIONS.first { it.key == "cardiovascular" }
        assertEquals(false, heart.shownSpecs(emptyMap()).any { it.field == "hrv_sdnn_avg_30d" })
        assertEquals(true, heart.shownSpecs(mapOf("hrv_sdnn_avg_30d" to Metric("hrv_sdnn_avg_30d", 41.0, null, emptyList())))
            .any { it.field == "hrv_sdnn_avg_30d" })
        assertEquals(true, heart.shownSpecs(emptyMap()).any { it.field == "hrv_rmssd_avg_30d" })
        val activity = SECTIONS.first { it.key == "activity" }.specs.map { it.field }
        assertEquals(listOf("median_daily_steps_30d", "workout_minutes_per_day_30d"), activity.take(2))
        assertEquals(false, "active_minutes_per_day_30d" in activity)
        assertEquals(false, "activity_trend_30d" in activity)
    }
}
