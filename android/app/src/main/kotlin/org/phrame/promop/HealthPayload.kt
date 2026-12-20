package org.phrame.promop

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset

/** One Health Connect reading, reduced to what Promop's sync route reads. */
data class HcRecord(val type: String, val id: String, val start: Instant, val end: Instant?, val value: Double,
                    val unit: String, val zoneOffset: ZoneOffset? = null, val source: String = "")
data class HcSleep(val id: String, val stage: String, val start: Instant, val end: Instant, val zoneOffset: ZoneOffset? = null, val source: String = "")
data class HcWorkout(val id: String, val start: Instant, val end: Instant, val zoneOffset: ZoneOffset? = null, val source: String = "",
                     val type: String = "", val title: String? = null, val distanceMeters: Double? = null,
                     val activeEnergyKcal: Double? = null, val averageHeartRate: Double? = null, val maxHeartRate: Double? = null)

/**
 * Builds the Open Wearables SDK's sync body (`{provider, data: {records, sleep, workouts}}`) that
 * Promop's `sdk/users/<id>/sync` route reads. Record ids are Health Connect's own, so sending a day
 * again is harmless: Promop keeps one row per id.
 */
object HealthPayload {
    const val PROVIDER = "health_connect"
    const val BATCH = 5000

    /** Health Connect's sleep stage numbers -> the stage names Promop counts as asleep (or not). */
    fun stageName(stage: Int): String = when (stage) {
        2 -> "sleeping"; 4 -> "light"; 5 -> "deep"; 6 -> "rem"
        1, 7 -> "awake"; 3 -> "out_of_bed"
        else -> "unknown"
    }

    fun bodies(records: List<HcRecord>, sleep: List<HcSleep>, workouts: List<HcWorkout>): List<JSONObject> {
        // Each batch holds records first, then sleep and workouts, in chunks Promop accepts.
        val out = mutableListOf<JSONObject>()
        records.chunked(BATCH).forEach { out += body(it, emptyList(), emptyList()) }
        sleep.chunked(BATCH).forEach { out += body(emptyList(), it, emptyList()) }
        workouts.chunked(BATCH).forEach { out += body(emptyList(), emptyList(), it) }
        return out
    }

    private fun body(r: List<HcRecord>, s: List<HcSleep>, w: List<HcWorkout>): JSONObject = JSONObject()
        .put("provider", PROVIDER)
        .put("data", JSONObject()
            .put("records", JSONArray(r.map { rec ->
                JSONObject().put("type", rec.type).put("id", rec.id).put("value", rec.value).put("unit", rec.unit)
                    .put("startDate", rec.start.toString()).apply {
                        rec.end?.let { put("endDate", it.toString()) }
                        rec.zoneOffset?.let { put("zoneOffset", it.id) }
                        source(rec.source)?.let { put("source", it) }
                    }
            }))
            .put("sleep", JSONArray(s.map { x ->
                JSONObject().put("id", x.id).put("stage", x.stage).put("startDate", x.start.toString())
                    .put("endDate", x.end.toString()).apply {
                        x.zoneOffset?.let { put("zoneOffset", it.id) }
                        source(x.source)?.let { put("source", it) }
                    }
            }))
            .put("workouts", JSONArray(w.map { x ->
                JSONObject().put("id", x.id).put("startDate", x.start.toString()).put("endDate", x.end.toString())
                    .apply {
                        x.zoneOffset?.let { put("zoneOffset", it.id) }
                        source(x.source)?.let { put("source", it) }
                        x.type.takeIf { it.isNotBlank() }?.let { put("type", it) }
                        x.title?.let { put("title", it) }
                        x.distanceMeters?.let { put("distanceMeters", it) }
                        x.activeEnergyKcal?.let { put("activeEnergyKcal", it) }
                        x.averageHeartRate?.let { put("averageHeartRate", it) }
                        x.maxHeartRate?.let { put("maxHeartRate", it) }
                    }
            })))

    /**
     * The app that wrote a reading (Health Connect's data origin, a package name), in the shape the
     * iPhone SDK sends. Two apps often write the same steps or sleep; Promop counts the larger
     * source's day, not the sum of both.
     */
    private fun source(app: String): JSONObject? = app.takeIf { it.isNotBlank() }?.let { JSONObject().put("appId", it) }
}
