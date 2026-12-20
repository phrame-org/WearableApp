package org.phrame.promop

import org.json.JSONObject
import java.time.LocalDate

data class Day(val date: LocalDate, val value: Double, val inWindow: Boolean)
/** One device's share of a metric, sent when two or more devices feed it. */
data class Source(val key: String, val label: String, val number: Double?, val days: List<Day>)
data class StandardCode(val system: String?, val code: String?)
data class Metric(val field: String, val number: Double?, val text: String?, val days: List<Day>,
                  val sources: List<Source> = emptyList(), val aggregate: String? = null,
                  val windowStart: LocalDate? = null, val windowEnd: LocalDate? = null,
                  val standardCode: StandardCode? = null)
data class Summary(val lastSyncAt: String?, val coverage: Double?, val metrics: Map<String, Metric>) {
    companion object {
        private fun parseDays(days: org.json.JSONArray?): List<Day> =
            (0 until (days?.length() ?: 0)).mapNotNull { i ->
                val d = days!!.getJSONObject(i)
                runCatching { Day(LocalDate.parse(d.getString("date")), d.getDouble("value"), d.optBoolean("in_window", true)) }.getOrNull()
            }

        private fun parseSources(arr: org.json.JSONArray?): List<Source> =
            (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                runCatching {
                    val o = arr!!.getJSONObject(i)
                    Source(o.getString("source"), o.optString("label").ifEmpty { o.getString("source") },
                        if (o.isNull("value")) null else o.getDouble("value"), parseDays(o.optJSONArray("days")))
                }.getOrNull()
            }

        fun parse(body: String): Summary? = try {
            val j = JSONObject(body)
            val arr = j.getJSONArray("metrics")
            val metrics = (0 until arr.length()).map { arr.getJSONObject(it) }.associate { m ->
                val v = if (m.isNull("value")) null else m.get("value")
                m.getString("field") to Metric(
                    m.getString("field"),
                    (v as? Number)?.toDouble(),
                    v as? String,
                    parseDays(m.optJSONArray("days")),
                    parseSources(m.optJSONArray("sources")),
                    m.optString("aggregate").ifEmpty { null },
                    m.optJSONObject("window")?.let { w -> runCatching { LocalDate.parse(w.getString("start")) }.getOrNull() },
                    m.optJSONObject("window")?.let { w -> runCatching { LocalDate.parse(w.getString("end")) }.getOrNull() },
                    m.optJSONObject("standard_code")?.let { c ->
                        StandardCode(c.optString("system").ifEmpty { null }, c.optString("code").ifEmpty { null }) },
                )
            }
            Summary(j.optString("last_sync_at").ifEmpty { null },
                if (j.isNull("coverage_ratio")) null else j.optDouble("coverage_ratio"), metrics)
        } catch (_: Exception) { null }
    }
}

class Spec(val field: String, val label: String, val unit: String, val digits: Int)
/** Tiles shown only when there is a figure for them (the rest always show, empty or not). */
val HIDDEN_WHEN_EMPTY = setOf("hrv_sdnn_avg_30d", "total_energy_per_day_30d", "sleep_efficiency_pct_avg_30d")

/** [section]'s tiles for [metrics]: those with no data and listed in [HIDDEN_WHEN_EMPTY] are left out. */
fun Section.shownSpecs(metrics: Map<String, Metric>): List<Spec> = specs.filter {
    it.field !in HIDDEN_WHEN_EMPTY || metrics[it.field]?.let { m -> m.number != null || m.text != null } == true
}

class Section(val key: String?, val title: String, val specs: List<Spec>)

/** The tiles, grouped as on the web Wearables tab. `key` ties a group to Promop's written note. */
val SECTIONS = listOf(
    Section("activity", "Activity", listOf(
        Spec("median_daily_steps_30d", "Daily steps", "steps", 0),
        Spec("workout_minutes_per_day_30d", "Workout minutes", "min per workout day", 0),
        Spec("distance_km_per_day_30d", "Distance", "km/day", 2),
        Spec("flights_climbed_per_day_30d", "Flights climbed", "per day", 0),
        Spec("active_energy_per_day_30d", "Active energy", "kcal/day", 0),
        Spec("basal_energy_per_day_30d", "Basal energy", "kcal/day", 0),
        Spec("total_energy_per_day_30d", "Total energy", "kcal/day", 0),
        Spec("sedentary_hours_per_day_30d", "Sedentary time", "hrs/day", 1))),
    Section(WORKOUTS_KEY, "Workouts", emptyList()),
    Section("sleep", "Sleep", listOf(
        Spec("sleep_duration_hours_avg_30d", "Avg sleep duration", "hrs", 1),
        Spec("deep_sleep_hours_avg_30d", "Avg deep sleep", "hrs", 1),
        Spec("light_sleep_hours_avg_30d", "Avg light sleep", "hrs", 1),
        Spec("rem_sleep_hours_avg_30d", "Avg REM sleep", "hrs", 1),
        Spec("awake_hours_avg_30d", "Avg time awake at night", "hrs", 1),
        Spec("time_in_bed_hours_avg_30d", "Avg time in bed", "hrs", 1),
        Spec("sleep_efficiency_pct_avg_30d", "Avg sleep efficiency", "%", 1))),
    Section("body", "Body", listOf(
        Spec("body_mass_avg_30d", "Body mass", "kg", 1),
        Spec("body_bmi_avg_30d", "Body mass index", "kg/m²", 1),
        Spec("body_fat_pct_avg_30d", "Body fat", "%", 1),
        Spec("body_water_pct_avg_30d", "Body water", "%", 1),
        Spec("muscle_mass_kg_avg_30d", "Muscle mass", "kg", 1),
        Spec("bone_mass_kg_avg_30d", "Bone mass", "kg", 1))),
    Section("cardiovascular", "Heart", listOf(
        Spec("resting_heart_rate_avg_30d", "Resting heart rate", "bpm", 0),
        Spec("heart_rate_max_avg_30d", "Avg daily max heart rate", "bpm", 1),
        Spec("heart_rate_min_avg_30d", "Avg daily min heart rate", "bpm", 1),
        Spec("heart_rate_mean_avg_30d", "Avg daily heart rate", "bpm", 1),
        Spec("systolic_bp_avg_30d", "Avg systolic BP", "mmHg", 1),
        Spec("diastolic_bp_avg_30d", "Avg diastolic BP", "mmHg", 1),
        Spec("hrv_rmssd_avg_30d", "HRV RMSSD", "ms", 1),
        Spec("hrv_sdnn_avg_30d", "HRV SDNN", "ms", 1),
        Spec("oxygen_saturation_min_30d", "Min SpO₂", "%", 1),
        Spec("oxygen_saturation_avg_30d", "Avg SpO₂", "%", 1),
        Spec("respiratory_rate_avg_30d", "Respiratory rate", "breaths/min", 1),
        Spec("vo2_max_avg_30d", "VO₂ max", "mL/kg/min", 1))),
    Section("gait-mobility", "Gait", listOf(
        Spec("walking_speed_avg_30d", "Walking speed", "km/hr", 2),
        Spec("walking_step_length_avg_30d", "Step length", "cm", 1),
        Spec("walking_double_support_pct_avg_30d", "Double support", "%", 1),
        Spec("walking_hr_avg_30d", "Walking heart rate", "bpm", 0))),
)

/** A number as a tile shows it. */
fun formatNumber(value: Double, digits: Int): String = "%.${digits}f".format(value)

/** A metric's value as shown on a tile. */
fun Metric?.display(digits: Int): String? {
    this ?: return null
    number?.let { return "%.${digits}f".format(it) }
    return text?.let { if (it == "insufficient_data") "Not enough data" else it.replace('_', ' ').replaceFirstChar(Char::uppercase) }
}

/** The Workouts tab has no tiles: it lists the recorded activities. */
const val WORKOUTS_KEY = "workouts"

/** One recorded activity from one device. */
data class Workout(val id: String, val source: String, val sourceLabel: String, val activityLabel: String,
                   val title: String?, val start: java.time.Instant, val end: java.time.Instant,
                   val durationMinutes: Double, val distanceKm: Double?, val activeEnergyKcal: Double?,
                   val avgHeartRate: Double?, val maxHeartRate: Double?,
                   /** Every device that recorded it (key to label), the longest recording first; empty from an older server. */
                   val sources: List<Pair<String, String>> = emptyList()) {
    /** The devices to name and filter by: [sources], else the one [source]. */
    val devices: List<Pair<String, String>> get() = sources.distinctBy { it.first }.ifEmpty { listOf(source to sourceLabel) }
    /** "Garmin + Apple Health". */
    val deviceLabels: String get() = devices.joinToString(" + ") { it.second }

    companion object {
        /** The newest-first list from `{"workouts": [...]}`; items that cannot be read are skipped, null if the body is not that. */
        fun parseList(body: String): List<Workout>? = try {
            val arr = JSONObject(body).getJSONArray("workouts")
            (0 until arr.length()).mapNotNull { i ->
                runCatching {
                    val o = arr.getJSONObject(i)
                    fun num(k: String) = if (o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() }
                    Workout(o.getString("id"), o.getString("source"),
                        o.optString("source_label").ifEmpty { o.getString("source") },
                        o.optString("activity_label").ifEmpty { o.optString("activity_type", "Workout") },
                        if (o.isNull("title")) null else o.optString("title").ifBlank { null },
                        java.time.Instant.parse(o.getString("start")), java.time.Instant.parse(o.getString("end")),
                        o.getDouble("duration_minutes"), num("distance_km"), num("active_energy_kcal"),
                        num("avg_heart_rate"), num("max_heart_rate"),
                        o.optJSONArray("sources")?.let { a ->
                            (0 until a.length()).mapNotNull { j ->
                                val d = a.optJSONObject(j) ?: return@mapNotNull null
                                if (d.isNull("source")) return@mapNotNull null
                                val key = d.optString("source").ifEmpty { return@mapNotNull null }
                                key to (if (d.isNull("source_label")) "" else d.optString("source_label")).ifEmpty { key }
                            }
                        }.orEmpty())
                }.getOrNull()
            }
        } catch (_: Exception) { null }
    }
}
