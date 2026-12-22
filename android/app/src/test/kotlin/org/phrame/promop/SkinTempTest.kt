package org.phrame.promop

import org.junit.Assert.*
import org.junit.Test

/** The "Skin Temp. vs Baseline" tile (#56): the one figure whose days go below zero. */
class SkinTempTest {
    private val field = "skin_temp_deviation_avg_30d"
    private val body = SECTIONS.first { it.key == "body" }

    private fun summary(value: String, days: String = "[]", sources: String = "[]") = Summary.parse(
        """{"last_sync_at":null,"coverage_ratio":null,"metrics":[
          {"field":"$field","metric":"skin_temperature_deviation","label":"Skin Temp. vs Baseline (°C)",
           "statistic":"mean","value":$value,"days":$days,"sources":$sources}]}""")!!

    private fun day(date: String, value: String) = """{"date":"$date","value":$value,"in_window":true}"""

    @Test fun theTileIsLastOnTheBodyTab() {
        assertEquals(listOf("bone_mass_kg_avg_30d", field), body.specs.map { it.field }.takeLast(2))
        val spec = body.specs.last()
        assertEquals("Skin Temp. vs Baseline", spec.label)
        assertEquals("°C", spec.unit)
        assertEquals(2, spec.digits)
        assertTrue(spec.signed)
        // No other tile is a difference from a baseline.
        assertEquals(listOf(field), SECTIONS.flatMap { it.specs }.filter { it.signed }.map { it.field })
    }

    @Test fun withoutTheServersEntryTheTileIsShownEmptyLikeTheOtherBodyTiles() {
        assertTrue(body.shownSpecs(emptyMap()).any { it.field == field })
        assertNull(emptyMap<String, Metric>()[field].display(2, signed = true))
        assertNull(summary("null").metrics.getValue(field).display(2, signed = true))
    }

    @Test fun aSignedNumberShowsWhichSideOfZeroItIsOn() {
        assertEquals("+0.30", formatNumber(0.3, 2, signed = true))
        assertEquals("-0.12", formatNumber(-0.12, 2, signed = true))
        assertEquals("-2.50", formatNumber(-2.5, 2, signed = true))
        assertEquals("0.00", formatNumber(0.0, 2, signed = true))
        // What rounds to zero has no sign: never "-0.00" or "+0.00".
        assertEquals("0.00", formatNumber(-0.004, 2, signed = true))
        assertEquals("0.00", formatNumber(0.004, 2, signed = true))
        // Unsigned, a number below zero still keeps its minus, and the other tiles are as before.
        assertEquals("-0.12", formatNumber(-0.12, 2))
        assertEquals("52.4", formatNumber(52.4, 1))
    }

    @Test fun aNegativeAverageAndItsDaysAreRead() {
        val days = "[${day("2026-12-19", "0.31")},${day("2026-12-20", "0")},${day("2026-12-21", "-0.45")}]"
        val sources = """[{"source":"Oura","label":"Oura Ring","value":-0.2,"days":[${day("2026-12-21", "-0.5")}]},
            {"source":"Whoop","label":"WHOOP","value":0.1,"days":[${day("2026-12-21", "-0.4")}]}]"""
        val m = summary("-0.12", days, sources).metrics.getValue(field)
        assertEquals(-0.12, m.number!!, 0.0)
        assertEquals("-0.12", m.display(2, signed = true))
        assertEquals(listOf(0.31, 0.0, -0.45), m.days.map { it.value })
        // The newest day is below zero and is still the day shown on the right of the tile.
        assertEquals(-0.45, m.latestDay()!!.value, 0.0)
        assertEquals(listOf(-0.2, 0.1), m.sources.map { it.number })
        assertEquals(-0.5, m.sources[0].days[0].value, 0.0)
    }

    @Test fun anAverageOfZeroIsAFigureNotNoData() {
        val m = summary("0").metrics.getValue(field)
        assertEquals(0.0, m.number!!, 0.0)
        assertEquals("0.00", m.display(2, signed = true))
        assertEquals("+0.30", summary("0.30").metrics.getValue(field).display(2, signed = true))
    }

    @Test fun theChartsAxisGoesBelowZeroAndKeepsZeroInViewForASignedMetric() {
        // Days on both sides of zero: the axis runs past both ends.
        val (lo, hi) = chartRange(listOf(-0.45, 0.0, 0.31), average = -0.12, includeZero = true)
        assertTrue(lo < -0.45 && hi > 0.31)
        // Every night warmer than usual: zero is still on the chart, for the baseline to be drawn at.
        val (warmLo, warmHi) = chartRange(listOf(0.2, 0.4), average = 0.3, includeZero = true)
        assertTrue(warmLo < 0.0 && warmHi > 0.4)
        // Every night cooler than usual.
        val (coolLo, coolHi) = chartRange(listOf(-0.4, -0.2), average = -0.3, includeZero = true)
        assertTrue(coolLo < -0.4 && coolHi > 0.0)
        // One day exactly on the baseline still has a range to draw in.
        val (flatLo, flatHi) = chartRange(listOf(0.0), includeZero = true)
        assertTrue(flatLo < 0.0 && flatHi > 0.0)
    }

    @Test fun otherChartsAreFittedToTheirDaysAsBefore() {
        val (lo, hi) = chartRange(listOf(60.0, 70.0), average = 65.0)
        assertEquals(59.2, lo, 1e-9)
        assertEquals(70.8, hi, 1e-9)
        // The average can lie outside the days shown.
        val (wideLo, wideHi) = chartRange(listOf(60.0, 70.0), average = 50.0)
        assertEquals(48.4, wideLo, 1e-9)
        assertEquals(71.6, wideHi, 1e-9)
        // Zero is not pulled into a chart that is not read against it.
        assertTrue(chartRange(listOf(60.0, 70.0)).first > 0.0)
    }
}
