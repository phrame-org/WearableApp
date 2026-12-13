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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.heightIn

/** The Wearables tab on a phone: written notes and recommendations, then each 30-day tile. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WearablesScreen(vm: AppViewModel) {
    LaunchedEffect(Unit) { if (vm.summary == null) vm.load() }
    Scaffold(topBar = {
        TopAppBar(title = { Text("PHRAME") }, actions = {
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
            item { HealthConnectCard(vm) }
            items(SECTIONS) { section ->
                val summary = vm.summary ?: return@items
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${section.title} (30-day)", style = MaterialTheme.typography.titleMedium)
                    section.key?.let { vm.notes[it] }?.let { NoteCard(it) }
                    // A plain grid inside a list: two columns, built row by row.
                    section.specs.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { spec -> Tile(spec, summary.metrics[spec.field], Modifier.weight(1f)) }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthConnectCard(vm: AppViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    ) { granted -> if (granted.containsAll(HealthConnect.PERMISSIONS)) vm.syncHealth() else vm.healthPermissionDenied() }
    val scope = rememberCoroutineScope()
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Health Connect", style = MaterialTheme.typography.titleMedium)
            when (vm.healthAvailability) {
                HealthConnect.Availability.READY -> {
                    Text("Sends the last 30 days of steps, sleep, heart rate and more that your watch and apps put in Health Connect.",
                        style = MaterialTheme.typography.bodySmall)
                    Button(enabled = vm.health != HealthState.SYNCING, onClick = {
                        scope.launch {
                            val hc = HealthConnect(context)
                            if (hc.hasAllPermissions()) vm.syncHealth() else ask.launch(hc.toRequest)
                        }
                    }) { Text(if (vm.health == HealthState.SYNCING) "Syncing…" else "Sync Health Connect") }
                }
                HealthConnect.Availability.NEEDS_INSTALL -> {
                    Text("Install or update Health Connect from Google Play, then come back.", style = MaterialTheme.typography.bodySmall)
                    Button({
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("market://details?id=com.google.android.apps.healthdata")))
                    }) { Text("Open Google Play") }
                }
                HealthConnect.Availability.UNSUPPORTED ->
                    Text("Health Connect is not available on this phone.", style = MaterialTheme.typography.bodySmall)
            }
            if (vm.healthMessage.isNotEmpty()) Text(vm.healthMessage, style = MaterialTheme.typography.bodySmall,
                color = if (vm.health == HealthState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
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

@Composable
private fun Tile(spec: Spec, metric: Metric?, modifier: Modifier) {
    val shown = metric.display(spec.digits)
    Card(modifier.heightIn(min = 112.dp), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(spec.label, style = MaterialTheme.typography.labelSmall, maxLines = 2)
            Text(shown ?: "—", style = MaterialTheme.typography.titleLarge, maxLines = 1)
            Text(if (shown == null) "No data" else spec.unit, style = MaterialTheme.typography.labelSmall)
            Sparkline(metric?.days.orEmpty().filter { it.inWindow }.map { it.value }, Modifier.fillMaxWidth().height(28.dp))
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
