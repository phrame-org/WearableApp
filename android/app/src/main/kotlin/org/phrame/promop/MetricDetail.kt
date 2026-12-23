package org.phrame.promop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/**
 * A metric in full, as on the iPhone: the 30-day figure on the left and the newest day's number
 * on the right, what the figure is, a chart of the daily values (the 30-day window shaded, days
 * outside it faded), each device's share when several feed the metric, and the device's name and
 * colour when one does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetricDetail(spec: Spec, metric: Metric?, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(spec.label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClose) { Text("Done") }
            }
            val shown = metric.display(spec.digits, spec.signed)
            if (shown != null) {
                val latest = if (metric?.number != null) metric.latestDay() else null
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(shown, style = MaterialTheme.typography.headlineLarge)
                        Text(spec.unit, style = MaterialTheme.typography.bodyMedium)
                    }
                    latest?.let { d ->
                        Column(horizontalAlignment = Alignment.End) {
                            Text(formatNumber(d.value, spec.digits, spec.signed), style = MaterialTheme.typography.headlineSmall, color = LATEST_GREEN)
                            Text(dayLabel(d.date), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            metric?.aggregate?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            metric?.standardCode?.let { sc ->
                Text(if (sc.system != null && sc.code != null) "Standard code  ${sc.system} ${sc.code}"
                    else "Standard code  None (no standard code exists for this measure)", style = MaterialTheme.typography.bodySmall)
            }
            var perDevice by remember { mutableStateOf(false) }
            val devices = metric?.sources.orEmpty()
            // One device: nothing to switch between, so it is named here and the line takes its colour.
            val only = metric?.soleSource()
            only?.let { s ->
                Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(sourceColor(s.key), CircleShape))
                    Text("From ${s.label}", style = MaterialTheme.typography.bodySmall, color = sourceColor(s.key))
                }
            }
            val series = detailSeries(metric, perDevice, MaterialTheme.colorScheme.primary)
            if (series.all { it.second.isEmpty() }) Text("No daily values yet.")
            else {
                if (devices.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!perDevice, { perDevice = false }, label = { Text("All devices") })
                    FilterChip(perDevice, { perDevice = true }, label = { Text("By device") })
                }
                DetailChart(series, metric?.windowStart, metric?.windowEnd, if (perDevice) null else metric?.number, spec.digits, spec.unit,
                    Modifier.fillMaxWidth().height(220.dp), spec.signed)
                Text("Shaded: the 30-day window the average covers. Faded points fall outside it.", style = MaterialTheme.typography.labelSmall)
                if (spec.signed) Text("Solid line at 0: your own baseline.", style = MaterialTheme.typography.labelSmall)
            }
            if (devices.size > 1) {
                Text("By device", style = MaterialTheme.typography.titleMedium)
                devices.forEach { s ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(s.label, Modifier.weight(1f), color = sourceColor(s.key))
                        Text(s.number?.let { formatNumber(it, spec.digits, spec.signed) } ?: "—")
                    }
                }
            }
        }
    }
}

/**
 * The detail chart's lines, each with its colour: one per device when [perDevice] is on, else the metric's own
 * days, in the device's colour when exactly one device feeds the metric and in [plain] otherwise.
 */
fun detailSeries(metric: Metric?, perDevice: Boolean, plain: Color): List<Pair<Color, List<Day>>> = when {
    metric == null -> emptyList()
    perDevice && metric.sources.isNotEmpty() -> metric.sources.map { sourceColor(it.key) to it.days }
    else -> listOf((metric.soleSource()?.let { sourceColor(it.key) } ?: plain) to metric.days)
}

@Composable
private fun DetailChart(series: List<Pair<Color, List<Day>>>, from: java.time.LocalDate?, to: java.time.LocalDate?,
                        average: Double?, digits: Int, unit: String, modifier: Modifier, signed: Boolean = false) {
    val all = series.flatMap { it.second }
    if (all.isEmpty()) { Spacer(modifier); return }
    val (lo, hi) = chartRange(all.map { it.value }, average, includeZero = signed)
    val first = all.minOf { it.date.toEpochDay() }; val last = all.maxOf { it.date.toEpochDay() }
    val span = (last - first).takeIf { it > 0 } ?: 1L
    val shade = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
    val rule = MaterialTheme.colorScheme.outline
    val grid = MaterialTheme.colorScheme.outlineVariant
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val ticks = (0..4).map { lo + (hi - lo) * it / 4 }
    val labels = ticks.map { formatNumber(it, digits, signed) }
    val axisWidth = with(LocalDensity.current) {
        (labels.maxOf { measurer.measure(it, labelStyle).size.width } + 8.dp.toPx()).toDp()
    }
    if (unit.isNotBlank()) Text(unit, style = MaterialTheme.typography.labelSmall)
    Row(modifier) {
        Canvas(Modifier.width(axisWidth).fillMaxHeight()) {
            ticks.forEachIndexed { i, t ->
                val m = measurer.measure(labels[i], labelStyle)
                val cy = (size.height * (1 - (t - lo) / (hi - lo))).toFloat()
                drawText(m, topLeft = Offset(size.width - m.size.width - 4.dp.toPx(),
                    (cy - m.size.height / 2f).coerceIn(0f, size.height - m.size.height)))
            }
        }
        Canvas(Modifier.weight(1f).fillMaxHeight()) {
            fun x(d: java.time.LocalDate) = size.width * (d.toEpochDay() - first) / span
            fun y(v: Double) = (size.height * (1 - (v - lo) / (hi - lo))).toFloat()
            ticks.forEach { t -> drawLine(grid, Offset(0f, y(t)), Offset(size.width, y(t)), 1f) }
            if (from != null && to != null) {
                val a = x(from).coerceIn(0f, size.width); val b = x(to).coerceIn(0f, size.width)
                drawRect(shade, Offset(a, 0f), androidx.compose.ui.geometry.Size(b - a, size.height))
            }
            // What a signed metric's days are read against: above the line is over the baseline, below it under.
            if (signed) drawLine(rule, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 2f)
            average?.let { drawLine(rule, Offset(0f, y(it)), Offset(size.width, y(it)), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))) }
            series.forEach { (color, days) ->
                val sorted = days.sortedBy { it.date }
                sorted.zipWithNext().forEach { (p, q) ->
                    drawLine(color, Offset(x(p.date), y(p.value)), Offset(x(q.date), y(q.value)), 3f)
                }
                sorted.forEach { d -> drawCircle(color.copy(alpha = if (d.inWindow) 1f else 0.35f), 5f, Offset(x(d.date), y(d.value))) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = axisWidth), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(java.time.LocalDate.ofEpochDay(first).toString(), style = MaterialTheme.typography.labelSmall)
        Text(java.time.LocalDate.ofEpochDay(last).toString(), style = MaterialTheme.typography.labelSmall)
    }
}
