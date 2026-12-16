package org.phrame.promop

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.heightIn

/** The Wearables tab on a phone: written notes and recommendations, then each 30-day tile. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WearablesScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { if (vm.summary == null) vm.load() }
    var picked by remember { mutableStateOf<Spec?>(null) }
    picked?.let { MetricDetail(it, vm.summary?.metrics?.get(it.field)) { picked = null } }
    Scaffold(topBar = {
        TopAppBar(title = {
            Column {
                Text("PHRAME")
                Text("Wearable Analytics", style = MaterialTheme.typography.bodySmall)
            }
        }, actions = {
            TextButton({ vm.load() }) { Text("Refresh") }
            IconButton({ vm.settingsOpen = true }) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
        })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            item {
                vm.accountEmail?.let { Text("Signed in as $it", style = MaterialTheme.typography.bodySmall) }
                if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                if (vm.loadError.isNotEmpty()) Text(vm.loadError, color = MaterialTheme.colorScheme.error)
                vm.summary?.let { s ->
                    s.lastSyncAt?.let { Text("Last sync $it", style = MaterialTheme.typography.bodySmall) }
                    s.coverage?.let { Text("Coverage ${(it * 100).toInt()}% of the last 30 days", style = MaterialTheme.typography.bodySmall) }
                    if (s.metrics.values.none { it.number != null || it.text != null }) {
                        Text("No data yet. Connect a wearable on Promop's Wearables tab; values appear here after its first sync.",
                            Modifier.padding(top = 8.dp))
                    }
                }
            }
            items(SECTIONS) { section ->
                val summary = vm.summary ?: return@items
                // Gait & Mobility is shown only when the patient has something in it.
                if (section.key == "gait-mobility" &&
                    section.specs.none { summary.metrics[it.field]?.let { m -> m.number != null || m.text != null } == true }) return@items
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${section.title} (30-day)", style = MaterialTheme.typography.titleMedium)
                    section.key?.let { vm.notes[it] }?.let { NoteCard(it) }
                    // A plain grid inside a list: two columns, built row by row.
                    section.specs.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { spec -> Tile(spec, summary.metrics[spec.field], Modifier.weight(1f)) { picked = spec } }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteCard(note: Note) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (note.summary.isNotEmpty()) Text(note.summary, style = MaterialTheme.typography.bodyMedium)
            note.recommendations.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** One colour per device, the same on every tile. */
fun sourceColor(key: String): Color = when (key.lowercase()) {
    "oura" -> Color(0xFF7E57C2)
    "whoop" -> Color(0xFFE53935)
    "garmin" -> Color(0xFF1E88E5)
    "apple" -> Color(0xFF43A047)
    else -> Color(0xFF8D6E63)
}

@Composable
private fun Tile(spec: Spec, metric: Metric?, modifier: Modifier, onClick: () -> Unit) {
    val shown = metric.display(spec.digits)
    val split = metric?.sources.orEmpty().filter { s -> s.days.any { it.inWindow } || s.number != null }
    Card(onClick, modifier.heightIn(min = 112.dp), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(spec.label, style = MaterialTheme.typography.labelSmall, maxLines = 2)
            Text(shown ?: "—", style = MaterialTheme.typography.titleLarge, maxLines = 1)
            Text(if (shown == null) "No data" else spec.unit, style = MaterialTheme.typography.labelSmall)
            if (split.size > 1) {
                // One number and one line per device, each in its own colour.
                split.forEach { s ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(sourceColor(s.key), CircleShape))
                        Text("${s.label} ${s.number?.let { formatNumber(it, spec.digits) } ?: "—"}",
                            style = MaterialTheme.typography.labelSmall, color = sourceColor(s.key), maxLines = 1)
                    }
                }
                MultiSparkline(split.map { sourceColor(it.key) to it.days.filter { d -> d.inWindow } }, Modifier.fillMaxWidth().height(36.dp))
            } else {
                Sparkline(metric?.days.orEmpty().filter { it.inWindow }.map { it.value }, Modifier.fillMaxWidth().height(28.dp))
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

/** The daily values of the 30-day window, small, with no axes. */
@Composable
fun Sparkline(values: List<Double>, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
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

/** One measure in full: its value, standard code, and daily chart, with a per-device view. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MetricDetail(spec: Spec, metric: Metric?, onDismiss: () -> Unit) {
    var perDevice by remember { mutableStateOf(false) }
    val multi = (metric?.sources?.size ?: 0) > 1
    val series: List<Pair<Color, List<Day>>> =
        if (perDevice && multi) metric!!.sources.map { sourceColor(it.key) to it.days }
        else listOf(MaterialTheme.colorScheme.primary to metric?.days.orEmpty())
    val all = series.flatMap { it.second }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(spec.label, style = MaterialTheme.typography.titleLarge)
            metric.display(spec.digits)?.let { v ->
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(v, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    Text(spec.unit, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            metric?.standardCode?.let { sc ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Standard code", style = MaterialTheme.typography.bodySmall)
                    if (sc.system != null && sc.code != null) {
                        SelectionContainer { Text("${sc.system} ${sc.code}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                    } else Text("None (no standard code exists for this measure)", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (all.isEmpty()) Text("No daily values yet.") else {
                if (multi) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!perDevice, { perDevice = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("All devices") }
                    SegmentedButton(perDevice, { perDevice = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("By device") }
                }
                val lo = all.minOf { it.value }; val hi = all.maxOf { it.value }
                Row(Modifier.fillMaxWidth().height(220.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                        Text(formatNumber(hi, spec.digits), style = MaterialTheme.typography.labelSmall)
                        Text(formatNumber(lo, spec.digits), style = MaterialTheme.typography.labelSmall)
                    }
                    DetailChart(series, metric?.number.takeIf { !perDevice }, Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(all.minOf { it.date }.toString(), style = MaterialTheme.typography.labelSmall)
                    Text(all.maxOf { it.date }.toString(), style = MaterialTheme.typography.labelSmall)
                }
                Text("Dashed line: the 30-day average. Faded points fall outside the 30-day window.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (multi) {
                Text("By device", style = MaterialTheme.typography.titleMedium)
                metric!!.sources.forEach { s ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(sourceColor(s.key), CircleShape)); Text(s.label)
                        }
                        Text(s.number?.let { formatNumber(it, spec.digits) } ?: "—")
                    }
                }
            }
        }
    }
}

/** Daily values as lines and points on one scale, the average dashed, out-of-window days faded. */
@Composable
private fun DetailChart(series: List<Pair<Color, List<Day>>>, average: Double?, modifier: Modifier) {
    val all = series.flatMap { it.second }
    val lo = all.minOf { it.value }; val hi = all.maxOf { it.value }; val span = (hi - lo).takeIf { it > 0 } ?: 1.0
    val first = all.minOf { it.date.toEpochDay() }; val last = all.maxOf { it.date.toEpochDay() }
    val days = (last - first).takeIf { it > 0 } ?: 1L
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        fun x(d: Day) = size.width * (d.date.toEpochDay() - first) / days
        fun y(v: Double) = (size.height * (1 - (v - lo) / span)).toFloat()
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height))
        average?.takeIf { it in lo..hi }?.let {
            drawLine(Color.Gray, Offset(0f, y(it)), Offset(size.width, y(it)), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
        series.forEach { (color, points) ->
            val sorted = points.sortedBy { it.date }
            if (sorted.size > 1) {
                val path = Path()
                sorted.forEachIndexed { i, d -> if (i == 0) path.moveTo(x(d), y(d.value)) else path.lineTo(x(d), y(d.value)) }
                drawPath(path, color, style = Stroke(width = 4f))
            }
            sorted.forEach { d -> drawCircle(color.copy(alpha = if (d.inWindow) 1f else 0.35f), 6f, Offset(x(d), y(d.value))) }
        }
    }
}
