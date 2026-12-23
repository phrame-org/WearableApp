package org.phrame.promop

import org.junit.Assert.*
import org.junit.Test

class SourcesTest {
    private val body = """{"last_sync_at":"2026-12-13T00:00:00+00:00","coverage_ratio":0.57,"metrics":[
      {"field":"resting_heart_rate_avg_30d","value":53,"days":[{"date":"2026-12-10","value":52.0,"in_window":true},{"date":"2026-12-11","value":54.0,"in_window":true}],
       "sources":[{"source":"Oura","label":"Oura Ring","value":52.4,"days":[{"date":"2026-12-10","value":52.0,"in_window":true},{"date":"2026-12-11","value":53.0,"in_window":true}]},
                  {"source":"Whoop","label":"WHOOP","value":57.75,"days":[{"date":"2026-12-11","value":57.0,"in_window":true}]}]},
      {"field":"median_daily_steps_30d","value":5178,"days":[{"date":"2026-12-10","value":2080.0,"in_window":true}]}]}"""

    @Test fun perDeviceNumbersAndDaysAreRead() {
        val m = Summary.parse(body)!!.metrics.getValue("resting_heart_rate_avg_30d")
        assertEquals(listOf("Oura", "Whoop"), m.sources.map { it.key })
        assertEquals(listOf("Oura Ring", "WHOOP"), m.sources.map { it.label })
        assertEquals(52.4, m.sources[0].number!!, 0.0)
        assertEquals(2, m.sources[0].days.size)
        assertEquals(1, m.sources[1].days.size)
    }

    @Test fun aMetricWithNoSourcesListHasNoSplit() {
        assertTrue(Summary.parse(body)!!.metrics.getValue("median_daily_steps_30d").sources.isEmpty())
    }

    @Test fun eachDeviceHasItsOwnColour() {
        assertNotEquals(sourceColor("Oura"), sourceColor("Whoop"))
        assertNotEquals(sourceColor("Garmin"), sourceColor("Oura"))
        assertEquals(sourceColor("OURA"), sourceColor("oura"))
    }

    @Test fun numbersUseTheTilesDigits() {
        assertEquals("57.8", formatNumber(57.75, 1))
        assertEquals("53", formatNumber(52.6, 0))
    }
}
