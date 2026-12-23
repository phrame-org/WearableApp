package org.phrame.promop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate

data class Day(val date: LocalDate, val value: Double, val inWindow: Boolean)
/**
 * One device's share of a metric: its own 30-day figure and days. The server sends one entry per device that
 * holds a row for the metric (an older server: only when two or more do, else none).
 */
data class Source(val key: String, val label: String, val number: Double?, val days: List<Day>)
data class StandardCode(val system: String?, val code: String?)
data class Metric(val field: String, val number: Double?, val text: String?, val days: List<Day>,
                  val sources: List<Source> = emptyList(), val aggregate: String? = null,
                  val windowStart: LocalDate? = null, val windowEnd: LocalDate? = null,
                  val standardCode: StandardCode? = null)
data class Summary(val lastSyncAt: String?, val coverage: Double?, val metrics: Map<String, Metric>,
                   /** When data last reached the record, from any source; null from a server that does not say. */
                   val lastReceivedAt: String? = null) {
    /**
     * The last day the figures run to. Promop's `last_sync_at` is that day at midnight in its own zone,
     * not a time anything synced, so the date is read as written: as an instant it is the day before
     * anywhere west of the server.
     */
    val dataThrough: LocalDate? get() = lastSyncAt?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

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
                if (j.isNull("coverage_ratio")) null else j.optDouble("coverage_ratio"), metrics,
                if (j.isNull("last_received_at")) null else j.optString("last_received_at").ifEmpty { null })
        } catch (_: Exception) { null }
    }
}

/**
 * The devices behind a tile's 30-day figure: those with a figure of their own or a day in the window.
 * None: no device is named (an older server names none for a metric one device feeds). One: the tile names
 * it. Several: one row and one line each.
 */
fun Metric.tileSources(): List<Source> = sources.filter { s -> s.number != null || s.days.any { it.inWindow } }

/** The device every value comes from, when the server names exactly one. */
fun Metric.soleSource(): Source? = sources.singleOrNull()

/**
 * One tile. [signed] marks a difference from a baseline: its values go below zero, are shown with their
 * sign, and its chart keeps zero in view.
 */
class Spec(val field: String, val label: String, val unit: String, val digits: Int, val signed: Boolean = false)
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
        Spec("bone_mass_kg_avg_30d", "Bone mass", "kg", 1),
        // The night's skin temperature against the wearer's own baseline (Oura, Garmin, WHOOP).
        Spec("skin_temp_deviation_avg_30d", "Skin Temp. vs Baseline", "°C", 2, signed = true))),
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

/**
 * A number as a tile shows it. A [signed] one (a difference from a baseline, which is as often below zero as
 * above) says which side it is on: "+0.30", "-0.12", and "0.00" for zero or what rounds to it.
 */
fun formatNumber(value: Double, digits: Int, signed: Boolean = false): String {
    val shown = "%.${digits}f".format(value)
    if (!signed) return shown
    val rounded = "%.${digits}f".format(java.util.Locale.ROOT, value).toDouble()
    return when {
        rounded > 0 -> "+$shown"
        rounded < 0 -> shown
        else -> "%.${digits}f".format(0.0)   // never "-0.00"
    }
}

/**
 * The lowest and highest value a chart's axis runs between: the days and the average, with a little room
 * above and below. [includeZero] keeps zero in view, for a metric whose days are read against it.
 */
fun chartRange(values: List<Double>, average: Double? = null, includeZero: Boolean = false): Pair<Double, Double> {
    val all = values + listOfNotNull(average, if (includeZero) 0.0 else null)
    val lo = all.min(); val hi = all.max()
    val pad = ((hi - lo) * 0.08).takeIf { it > 0 } ?: 1.0
    return lo - pad to hi + pad
}

/** A metric's value as shown on a tile. */
fun Metric?.display(digits: Int, signed: Boolean = false): String? {
    this ?: return null
    number?.let { return formatNumber(it, digits, signed) }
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

/** What a workout tip is about; [label] is shown in words beside every tip (never told by colour alone). */
enum class TipKind(val key: String, val label: String) {
    DO_MORE("do_more", "Do more"), EASE_OFF("ease_off", "Ease off"), KEEP_UP("keep_up", "Keep up"), INSIGHT("insight", "Insight")
}

data class WorkoutTip(val kind: TipKind, val text: String)

/**
 * The tips Claude wrote on the server about the recorded workouts: [summary] is about the last 30 days,
 * [recent] about the last three (empty when the server had nothing to say).
 */
data class WorkoutInsights(val summary: String, val recent: String, val tips: List<WorkoutTip>)

/** One answer of the `workout-insights` route. [pending] means the note is still being written. */
data class WorkoutInsightsAnswer(val pending: Boolean, val insights: WorkoutInsights?) {
    /**
     * What the panel shows after this answer: the tips it carries; with none, what is on screen stays only
     * while the note is still being written, and otherwise there is no panel.
     */
    fun shown(current: WorkoutInsights?): WorkoutInsights? = insights ?: if (pending) current else null

    companion object {
        /**
         * Read leniently: a field that is missing or of the wrong type is left out and never an error, a tip with
         * an unknown kind or no text is skipped, and a deployment with no AI key (`available` false) has nothing.
         */
        fun parse(body: String): WorkoutInsightsAnswer {
            val j = try { JSONObject(body) } catch (_: Exception) { null }
            if (j == null || j.opt("available") != true) return WorkoutInsightsAnswer(false, null)
            val pending = j.opt("pending") == true
            val raw = j.opt("insights") as? JSONObject ?: return WorkoutInsightsAnswer(pending, null)
            // Not optString: it makes a string of a number, and "null" of a null.
            fun text(o: JSONObject, k: String) = (o.opt(k) as? String).orEmpty().trim()
            val arr = raw.opt("tips") as? org.json.JSONArray
            val tips = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                val t = arr!!.opt(i) as? JSONObject ?: return@mapNotNull null
                val kind = text(t, "kind").let { k -> TipKind.values().firstOrNull { it.key == k } } ?: return@mapNotNull null
                text(t, "text").takeIf { it.isNotEmpty() }?.let { WorkoutTip(kind, it) }
            }.take(INSIGHTS_MAX_TIPS)
            val insights = WorkoutInsights(text(raw, "summary"), text(raw, "recent"), tips)
            val empty = insights.summary.isEmpty() && insights.recent.isEmpty() && tips.isEmpty()
            return WorkoutInsightsAnswer(pending, if (empty) null else insights)
        }
    }
}

/** While the server is still writing the tips they are asked for again: after 6 seconds, at most three more times. */
const val INSIGHTS_RETRIES = 3
const val INSIGHTS_RETRY_MS = 6_000L
/** The server writes at most four tips; no more than that are ever shown. */
const val INSIGHTS_MAX_TIPS = 4

/**
 * Asks for the workout tips and tells [show] what the panel should show now (null: no panel).
 * They are asked for only when the list has a workout ([hasWorkouts]); [current] is what is on screen.
 * [account] is the record signed in right now: an answer that comes back after it changed belongs to another
 * account, so it is dropped and there is no panel.
 * [fetch] is one request, null when it failed (an older server's 404, 401/403, no network): no panel.
 * Still pending after the last try, whatever is on screen stays and the asking stops.
 * Cancelled (a newer load, sign-out), it shows nothing more and asks no more.
 */
suspend fun loadWorkoutInsights(
    hasWorkouts: Boolean, current: WorkoutInsights?, account: () -> String?,
    fetch: suspend () -> WorkoutInsightsAnswer?, show: (WorkoutInsights?) -> Unit,
) {
    if (!hasWorkouts) { show(null); return }
    val who = account()
    var shown = current
    repeat(INSIGHTS_RETRIES + 1) { attempt ->
        val answer = fetch().takeIf { account() == who } ?: run { show(null); return }
        shown = answer.shown(shown)
        show(shown)
        if (!answer.pending || attempt == INSIGHTS_RETRIES) return
        kotlinx.coroutines.delay(INSIGHTS_RETRY_MS)
    }
}

/**
 * Keeps the asking for the workout tips in one place: one chain of requests at a time, a new [load] taking
 * the place of the last, and [clear] (sign-out, account deletion) stopping it, so tips from one account never
 * show for another. [show] is told what the panel should show now (null: no panel).
 */
class WorkoutTipsLoader(
    private val scope: CoroutineScope, private val account: () -> String?,
    private val fetch: suspend (base: String) -> WorkoutInsightsAnswer?, private val show: (WorkoutInsights?) -> Unit,
) {
    private var job: Job? = null
    private var shown: WorkoutInsights? = null

    fun load(base: String, hasWorkouts: Boolean) {
        job?.cancel()
        job = scope.launch { loadWorkoutInsights(hasWorkouts, shown, account, { fetch(base) }) { set(it) } }
    }

    fun clear() { job?.cancel(); set(null) }

    private fun set(tips: WorkoutInsights?) { shown = tips; show(tips) }
}
