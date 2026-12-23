package org.phrame.promop

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

/** Which device a metric comes from (#58): named when exactly one device feeds it, as before for none or several. */
class SingleDeviceTest {
    private val field = "skin_temp_deviation_avg_30d"
    private val plain = Color(0xFF123456)

    private fun metric(value: String = "-0.12", days: String = "[]", sources: String?) = Summary.parse(
        """{"last_sync_at":null,"coverage_ratio":null,"metrics":[
          {"field":"$field","label":"A metric","statistic":"mean","value":$value,"days":$days${sources?.let { ""","sources":$it""" } ?: ""}}]}""",
    )!!.metrics.getValue(field)

    private fun day(date: String, value: String, inWindow: Boolean = true) = """{"date":"$date","value":$value,"in_window":$inWindow}"""

    private fun source(key: String, label: String, value: String, days: String = "[]") =
        """{"source":"$key","label":"$label","value":$value,"days":$days}"""

    @Test fun oneDeviceIsReadAndNamed() {
        val nights = "[${day("2026-12-20", "0.31")},${day("2026-12-21", "-0.45")}]"
        val m = metric(days = nights, sources = "[${source("Oura", "Oura Ring", "-0.12", nights)}]")
        assertEquals(listOf("Oura"), m.sources.map { it.key })
        assertEquals("Oura Ring", m.sources[0].label)
        assertEquals(-0.12, m.sources[0].number!!, 0.0)
        assertEquals(listOf(0.31, -0.45), m.sources[0].days.map { it.value })
        // The tile names the device and the detail says where the values come from.
        assertEquals(listOf("Oura Ring"), m.tileSources().map { it.label })
        assertEquals("Oura Ring", m.soleSource()?.label)
        // The signed figure and its newest day are still the tile's own.
        assertEquals(formatNumber(-0.12, 2, signed = true), m.display(2, signed = true))
        assertEquals(-0.45, m.latestDay()!!.value, 0.0)
    }

    @Test fun oneDevicesLineIsInItsColour() {
        val nights = "[${day("2026-12-20", "0.31")},${day("2026-12-21", "-0.45")}]"
        val m = metric(days = nights, sources = "[${source("Oura", "Oura Ring", "-0.12", nights)}]")
        val series = detailSeries(m, perDevice = false, plain = plain)
        assertEquals(listOf(sourceColor("Oura")), series.map { it.first })
        assertEquals(m.days, series.single().second)
    }

    @Test fun noDeviceNamesNothing() {
        // What a server without the change sends for a metric one device feeds, and any server for a metric
        // with no device rows: an empty list, or no list at all.
        for (sources in listOf("[]", null)) {
            val m = metric(days = "[${day("2026-12-20", "0.31")},${day("2026-12-21", "-0.45")}]", sources = sources)
            assertTrue(m.sources.isEmpty())
            assertTrue(m.tileSources().isEmpty())
            assertNull(m.soleSource())
            assertEquals(listOf(plain to m.days), detailSeries(m, perDevice = false, plain = plain))
            assertEquals(-0.45, m.latestDay()!!.value, 0.0)
        }
        assertTrue(detailSeries(null, perDevice = false, plain = plain).isEmpty())
    }

    @Test fun severalDevicesAreComparedAsBefore() {
        val m = metric(days = "[${day("2026-12-21", "-0.45")}]", sources =
            "[${source("Oura", "Oura Ring", "-0.2", "[${day("2026-12-21", "-0.5")}]")},${source("Whoop", "WHOOP", "0.1", "[${day("2026-12-21", "-0.4")}]")}]")
        assertEquals(listOf("Oura", "Whoop"), m.tileSources().map { it.key })
        // Several devices: the detail has its switch and list, not the one-device line.
        assertNull(m.soleSource())
        // "All devices" is one plain line; "By device" one line each in its colour.
        assertEquals(listOf(plain to m.days), detailSeries(m, perDevice = false, plain = plain))
        assertEquals(listOf(sourceColor("Oura"), sourceColor("Whoop")), detailSeries(m, perDevice = true, plain = plain).map { it.first })
    }

    @Test fun aDeviceWithNothingInTheWindowIsNotNamedOnTheTile() {
        // Its only day is outside the 30 days and it has no figure, so the tile's value owes it nothing.
        val old = source("Garmin", "Garmin", "null", "[${day("2026-10-01", "0.2", inWindow = false)}]")
        val alone = metric(value = "null", sources = "[$old]")
        assertTrue(alone.tileSources().isEmpty())
        // The detail still says whose the faded days are.
        assertEquals("Garmin", alone.soleSource()?.label)
        // Next to a device that does feed the figure, only that one is named.
        val both = metric(sources = "[${source("Oura", "Oura Ring", "-0.12", "[${day("2026-12-21", "-0.45")}]")},$old]")
        assertEquals(listOf("Oura Ring"), both.tileSources().map { it.label })
        assertNull(both.soleSource())
    }

    @Test fun aDeviceWithAFigureButNoDaysIsStillNamed() {
        assertEquals(listOf("WHOOP"), metric(sources = "[${source("Whoop", "WHOOP", "0.1")}]").tileSources().map { it.label })
    }

    @Test fun aDeviceWithNoLabelIsNamedByItsKey() {
        assertEquals("Oura", metric(sources = """[{"source":"Oura","value":-0.1,"days":[]}]""").soleSource()?.label)
    }
}
