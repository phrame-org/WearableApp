package org.phrame.promop

import androidx.compose.ui.semantics.contentDescription
import kotlin.math.roundToInt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.heightIn

/** The Wearables tab on a phone: written notes and recommendations, then each 30-day tile. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WearablesScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { if (vm.summary == null) vm.refresh() }
    Scaffold(topBar = {
        TopAppBar(title = {
            Column {
                Text("PHRAME")
                Text("Wearable Analytics", style = MaterialTheme.typography.bodySmall)
            }
        }, actions = {
            // The signed-in account's email sits at the upper right, over the buttons.
            Column(horizontalAlignment = Alignment.End) {
                vm.accountEmail?.let {
                    Text(it, Modifier.widthIn(max = 200.dp).padding(end = 12.dp), style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ vm.refresh() }, Modifier.height(40.dp), enabled = !vm.loading) { Text("Refresh") }
                    IconButton({ vm.settingsOpen = true }, Modifier.size(40.dp)) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                }
            }
        })
    }) { pad ->
        // One tab per section, as on the web; Gait & Mobility only when the patient has something in it.
        val sections = SECTIONS.filter { section ->
            section.key != "gait-mobility" || vm.summary?.let { s ->
                section.specs.any { s.metrics[it.field]?.let { m -> m.number != null || m.text != null } == true }
            } == true
        }
        var selected by rememberSaveable { mutableStateOf(0) }
        var picked by remember { mutableStateOf<Spec?>(null) }
        val tab = selected.coerceIn(0, sections.lastIndex)
        Column(Modifier.padding(pad).fillMaxSize()) {
            // Short titles; a scrolling row so six tabs still read at 360dp or with a large system font.
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                sections.forEachIndexed { i, section ->
                    Tab(selected = i == tab, onClick = { selected = i },
                        text = { Text(section.title, maxLines = 1, style = MaterialTheme.typography.labelLarge) })
                }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                item {
                    if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                    if (vm.loadError.isNotEmpty()) Text(vm.loadError, color = MaterialTheme.colorScheme.error)
                    if (vm.refreshNote.isNotEmpty()) Text(vm.refreshNote, style = MaterialTheme.typography.bodySmall)
                    vm.summary?.let { s ->
                        // The day the figures run to. When data last arrived, and the coverage, are at the foot of the tab.
                        s.dataThrough?.let {
                            Text("Data through ${it.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))}",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (s.metrics.values.none { it.number != null || it.text != null }) {
                            Text("No data yet. Connect a wearable on Promop's Wearables tab; values appear here after its first sync.",
                                Modifier.padding(top = 8.dp))
                        }
                    }
                }
                if (sections[tab].key == WORKOUTS_KEY) {
                    if (vm.summary != null) workoutItems(vm.workouts, vm.workoutsError, vm.workoutTips.takeIf { vm.ai.granted })
                } else {
                    item {
                        val summary = vm.summary ?: return@item
                        val section = sections[tab]
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${section.title} (30-day)", style = MaterialTheme.typography.titleMedium)
                            section.key?.takeIf { vm.ai.granted }?.let { vm.notes[it] }?.let { NoteCard(it) }
                            // A plain grid inside a list: two columns, built row by row.
                            section.shownSpecs(summary.metrics).chunked(2).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    row.forEach { spec -> Tile(spec, summary.metrics[spec.field], Modifier.weight(1f)) { picked = spec } }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                // When data last arrived (a real time) and the coverage, in small print at the bottom of every tab.
                vm.summary?.let { s ->
                    item {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            listOfNotNull(
                                lastSync(s, vm.services.values)?.let { "Last sync ${it.shownAsSyncTime()}" },
                                s.coverage?.let { "Coverage ${(it * 100).toInt()}% of the last 30 days" },
                            ).forEach {
                                Text(it, style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
        picked?.let { spec -> MetricDetail(spec, vm.summary?.metrics?.get(spec.field)) { picked = null } }
    }
}

/** The recorded activities from each device, a day at a time, newest first, with a device filter when there are several. */
@OptIn(ExperimentalLayoutApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.workoutItems(
    workouts: List<Workout>, error: String, tips: WorkoutInsights? = null,
) {
    item {
        var picked by rememberSaveable { mutableStateOf<String?>(null) }
        val all = remember(workouts) { workouts.sortedByDescending { it.start } }
        val devices = all.flatMap { it.devices }.distinctBy { it.first }
        // A device that is no longer in the list (a refresh dropped it) is not a filter: show everything.
        val device = picked?.takeIf { p -> devices.any { it.first == p } }
        val shown = all.filter { device == null || it.devices.any { d -> d.first == device } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Workouts (last 90 days)", style = MaterialTheme.typography.titleMedium)
            if (tips != null && workouts.isNotEmpty()) WorkoutTipsCard(tips)
            if (devices.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(device == null, { picked = null }, { Text("All devices") })
                    devices.forEach { (key, label) ->
                        FilterChip(device == key, { picked = key }, { Text(label) },
                            leadingIcon = { Box(Modifier.size(8.dp).background(sourceColor(key), CircleShape)) })
                    }
                }
            }
            if (error.isNotEmpty()) Text("Could not load workouts: $error", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
            if (shown.isEmpty() && error.isEmpty()) Text("No workouts recorded yet. Activities from your devices appear here after they sync.",
                style = MaterialTheme.typography.bodyMedium)
            shown.groupBy { workoutDay(it) }.forEach { (day, list) ->
                Text(dayLabel(day), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                list.forEach { WorkoutRow(it) }
            }
        }
    }
}

private fun workoutDay(w: Workout) = w.start.atZone(java.time.ZoneId.systemDefault()).toLocalDate()

@Composable
private fun WorkoutRow(w: Workout) {
    val time = java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
        .format(w.start.atZone(java.time.ZoneId.systemDefault()))
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(sourceColor(w.source), CircleShape))
                Text(workoutHeading(w), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1)
                Text(time, style = MaterialTheme.typography.labelSmall)
            }
            Text(workoutDetail(w), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The row's heading as on iOS: "Morning run · Running", or just the activity when there is no title. */
fun workoutHeading(w: Workout): String = w.title?.let { "$it · ${w.activityLabel}" } ?: w.activityLabel

/** "Garmin · 45 min · 8.20 km · 520 kcal · avg 142 bpm", leaving out what the device did not record. Rounded, not cut off, as on iOS. */
fun workoutDetail(w: Workout): String = listOfNotNull(
    w.deviceLabels,
    "${w.durationMinutes.roundToInt()} min",
    w.distanceKm?.let { "%.2f km".format(it) },
    w.activeEnergyKcal?.let { "${it.roundToInt()} kcal" },
    w.avgHeartRate?.let { "avg ${it.roundToInt()} bpm" },
    w.maxHeartRate?.let { "max ${it.roundToInt()} bpm" },
).joinToString(" · ")

@Composable
private fun NoteCard(note: Note) {
    NoteBubble("AI-written summary") {
        if (note.summary.isNotEmpty()) Text(note.summary, style = MaterialTheme.typography.bodyMedium)
        note.recommendations.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        Text("Written by an AI from your data. Not medical advice; check with your care team.",
            style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * The tips Claude wrote on the server about the recorded workouts: the last 30 days, the last few days, then
 * each tip under its kind in words. Collapses with the section notes (one choice for every bubble).
 */
@Composable
private fun WorkoutTipsCard(tips: WorkoutInsights) {
    NoteBubble("AI-written workout tips") {
        if (tips.summary.isNotEmpty()) Labelled("Last 30 days", tips.summary, MaterialTheme.typography.bodyMedium)
        if (tips.recent.isNotEmpty()) Labelled("Last few days", tips.recent, MaterialTheme.typography.bodyMedium)
        tips.tips.forEach { Labelled(it.kind.label, it.text, MaterialTheme.typography.bodySmall) }
        Text("Written by AI from every device's recorded workouts of the last 30 days. Not medical advice.",
            style = MaterialTheme.typography.labelSmall)
    }
}

/** A label in bold over its text, read out as one. */
@Composable
private fun Labelled(label: String, text: String, style: androidx.compose.ui.text.TextStyle) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text(text, style = style)
    }
}

/** An AI-written bubble with a heading to collapse or open it. */
@Composable
private fun NoteBubble(title: String, content: @Composable ColumnScope.() -> Unit) {
    // Open by default; the choice is kept between launches and holds for every section.
    val prefs = LocalContext.current.getSharedPreferences("promop", android.content.Context.MODE_PRIVATE)
    var expanded by remember { mutableStateOf(prefs.getBoolean(TIPS_EXPANDED, true)) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = if (expanded) "Collapse tips" else "Expand tips") {
                    expanded = !expanded
                    prefs.edit().putBoolean(TIPS_EXPANDED, expanded).apply()
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text(if (expanded) "\u25B2" else "\u25BC", style = MaterialTheme.typography.labelSmall)
            }
            if (expanded) content()
        }
    }
}

private const val TIPS_EXPANDED = "tipsExpanded"

/** One colour per device, the same on every tile. */
fun sourceColor(key: String): Color = when (key.lowercase()) {
    "oura" -> Color(0xFF7E57C2)
    "whoop" -> Color(0xFFE53935)
    "garmin" -> Color(0xFF1E88E5)
    "apple" -> Color(0xFF43A047)
    else -> Color(0xFF8D6E63)
}

@Composable
private fun Tile(spec: Spec, metric: Metric?, modifier: Modifier, onClick: () -> Unit = {}) {
    val shown = metric.display(spec.digits, spec.signed)
    val split = metric?.tileSources().orEmpty()
    Card(onClick, modifier.heightIn(min = 112.dp), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(spec.label, style = MaterialTheme.typography.labelSmall, maxLines = 2)
            val latest = if (metric?.number != null) metric.latestDay() else null
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(shown ?: "—", style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    Text(if (shown == null) "No data" else spec.unit, style = MaterialTheme.typography.labelSmall)
                }
                // The newest day the figure covers (yesterday's steps, last night's sleep, today's weight), on the right.
                latest?.let { d ->
                    Column(horizontalAlignment = Alignment.End) {
                        LatestNumber(metric!!, d, spec, MaterialTheme.typography.titleMedium)
                        Text(dayLabel(d.date), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
            if (split.size > 1) {
                // One number and one line per device, each in its own colour.
                split.forEach { s ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(sourceColor(s.key), CircleShape))
                        Text("${s.label} ${s.number?.let { formatNumber(it, spec.digits, spec.signed) } ?: "—"}",
                            style = MaterialTheme.typography.labelSmall, color = sourceColor(s.key), maxLines = 1)
                    }
                }
                MultiSparkline(split.map { sourceColor(it.key) to it.days.filter { d -> d.inWindow } }, Modifier.fillMaxWidth().height(36.dp))
            } else {
                // One device feeds the figure: its name, with no number (the tile's value is that device's),
                // and the line in its colour. No device named: the plain line, as before.
                val one = split.singleOrNull()
                one?.let { s ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(sourceColor(s.key), CircleShape))
                        Text(s.label, style = MaterialTheme.typography.labelSmall, color = sourceColor(s.key), maxLines = 1)
                    }
                }
                Sparkline(metric?.days.orEmpty().filter { it.inWindow }.map { it.value }, Modifier.fillMaxWidth().height(28.dp),
                    one?.let { sourceColor(it.key) })
            }
        }
    }
}

/** Several devices' daily values on one shared scale, so the lines can be compared. */
@Composable
fun MultiSparkline(series: List<Pair<Color, List<Day>>>, modifier: Modifier = Modifier) {
    val all = series.flatMap { it.second }
    if (all.size < 2) { Spacer(modifier); return }
    val lo = all.minOf { it.value }; val hi = all.maxOf { it.value }; val span = (hi - lo).takeIf { it > 0 } ?: 1.0
    val first = all.minOf { it.date.toEpochDay() }; val last = all.maxOf { it.date.toEpochDay() }
    val days = (last - first).takeIf { it > 0 } ?: 1L
    Canvas(modifier) {
        series.forEach { (color, points) ->
            val sorted = points.sortedBy { it.date }
            val path = Path()
            sorted.forEachIndexed { i, d ->
                val x = size.width * (d.date.toEpochDay() - first) / days
                val y = (size.height * (1 - (d.value - lo) / span)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            if (sorted.size == 1) {   // a single day is a dot, not an invisible line
                val d = sorted[0]
                drawCircle(color, 4f, Offset(size.width * (d.date.toEpochDay() - first) / days,
                    (size.height * (1 - (d.value - lo) / span)).toFloat()))
            } else drawPath(path, color, style = Stroke(width = 3f))
        }
    }
}

/** The daily values of the 30-day window, small, with no axes; in [device]'s colour when one device feeds the metric. */
@Composable
fun Sparkline(values: List<Double>, modifier: Modifier = Modifier, device: Color? = null) {
    val color = device ?: MaterialTheme.colorScheme.primary
    if (values.size < 2) { Spacer(modifier); return }
    Canvas(modifier) {
        val lo = values.min(); val hi = values.max(); val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            val y = (size.height * (1 - (v - lo) / span)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 3f))
    }
}

/**
 * The newest day before today that the 30-day figure covers; today is still filling up, so it is only
 * used when there is nothing earlier. Sleep is dated by the day you wake, so today's is last night's and
 * is complete; so is a weigh-in.
 */
fun Metric.latestDay(today: java.time.LocalDate = java.time.LocalDate.now()): Day? {
    val pool = days.filter { it.date < today || (wholeToday && it.date == today) }.ifEmpty { days }
    return pool.filter { it.inWindow }.maxByOrNull { it.date } ?: pool.maxByOrNull { it.date }
}

/** The figures of a night, as opposed to a day. */
private val Metric.isSleep: Boolean
    get() = field.contains("sleep") || field == "awake_hours_avg_30d" || field == "time_in_bed_hours_avg_30d"

/** What a weigh-in gives: a reading, not a total that grows through the day. */
private val WEIGH_IN = setOf(
    "body_mass_avg_30d", "body_bmi_avg_30d", "body_fat_pct_avg_30d",
    "body_water_pct_avg_30d", "muscle_mass_kg_avg_30d", "bone_mass_kg_avg_30d",
)

/** Today's figure is already final. */
private val Metric.wholeToday: Boolean
    get() = isSleep || field in WEIGH_IN

enum class Trend { GOOD, BAD, NEUTRAL }

/**
 * The metrics where one direction is plainly better (true: higher). The others (weight and body
 * composition, light sleep, time in bed, basal energy, daily heart rate, skin temperature) stay neutral.
 */
private val HIGHER_IS_BETTER = mapOf(
    "median_daily_steps_30d" to true, "workout_minutes_per_day_30d" to true,
    "distance_km_per_day_30d" to true, "flights_climbed_per_day_30d" to true,
    "active_energy_per_day_30d" to true, "total_energy_per_day_30d" to true,
    "sedentary_hours_per_day_30d" to false,
    "sleep_duration_hours_avg_30d" to true, "deep_sleep_hours_avg_30d" to true,
    "rem_sleep_hours_avg_30d" to true, "sleep_efficiency_pct_avg_30d" to true, "awake_hours_avg_30d" to false,
    "resting_heart_rate_avg_30d" to false, "systolic_bp_avg_30d" to false, "diastolic_bp_avg_30d" to false,
    "hrv_rmssd_avg_30d" to true, "hrv_sdnn_avg_30d" to true,
    "oxygen_saturation_min_30d" to true, "oxygen_saturation_avg_30d" to true,
    "respiratory_rate_avg_30d" to false, "vo2_max_avg_30d" to true,
    "walking_speed_avg_30d" to true, "walking_step_length_avg_30d" to true,
    "walking_double_support_pct_avg_30d" to false, "walking_hr_avg_30d" to false,
)

enum class Movement(val arrow: String, val spoken: String) {
    UP("\u2191", "up"), DOWN("\u2193", "down"), FLAT("\u2014", "about the same")
}

/**
 * Which way [latestDay] went from the average of the window's days before it: flat when they differ by 10%
 * or less (0.2 for skin temperature, which averages near zero). Null when there is nothing to compare:
 * under 3 days to average, or the day is today (sleep and weigh-ins aside).
 */
fun Metric.movement(today: java.time.LocalDate = java.time.LocalDate.now()): Movement? {
    val last = latestDay(today)?.takeIf { it.date < today || wholeToday } ?: return null
    val before = days.filter { it.inWindow && it.date < last.date }.map { it.value }
    if (before.size < 3) return null
    val average = before.average()
    var change = last.value - average
    var limit = 0.2
    if (field != "skin_temp_deviation_avg_30d") {
        if (average == 0.0) return null
        change /= kotlin.math.abs(average)
        limit = 0.10
    }
    return when {
        kotlin.math.abs(change) <= limit -> Movement.FLAT
        change > 0 -> Movement.UP
        else -> Movement.DOWN
    }
}

/** Whether that movement is good news. Neutral when flat, or when neither direction is plainly better. */
fun Metric.trend(today: java.time.LocalDate = java.time.LocalDate.now()): Trend {
    val higherIsBetter = HIGHER_IS_BETTER[field] ?: return Trend.NEUTRAL
    val moved = movement(today)?.takeIf { it != Movement.FLAT } ?: return Trend.NEUTRAL
    return if ((moved == Movement.UP) == higherIsBetter) Trend.GOOD else Trend.BAD
}

val Trend.color: Color
    get() = when (this) {
        Trend.GOOD -> Color(0xFF2E7D32)
        Trend.BAD -> Color(0xFFC62828)
        Trend.NEUTRAL -> Color(0xFF1565C0)
    }

/** The newest day's arrow and number in their colour; a screen reader hears the comparison too. */
@Composable
fun LatestNumber(metric: Metric, day: Day, spec: Spec, style: androidx.compose.ui.text.TextStyle) {
    val trend = metric.trend()
    val movement = metric.movement()
    val shown = formatNumber(day.value, spec.digits, spec.signed)
    val verdict = when (trend) {
        Trend.GOOD -> "better than your average"
        Trend.BAD -> "worse than your average"
        Trend.NEUTRAL -> null
    }
    val spoken = listOfNotNull(shown, movement?.spoken, verdict).joinToString(", ")
    Row(Modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        movement?.let { Text(it.arrow, style = style, fontSize = style.fontSize * 0.85f, color = trend.color) }
        Text(shown, style = style, color = trend.color, maxLines = 1)
    }
}

/** "Today", "Yesterday", or the date, for the newest day's number. */
fun dayLabel(date: java.time.LocalDate, today: java.time.LocalDate = java.time.LocalDate.now()): String = when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> date.format(java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.getDefault()))
}
