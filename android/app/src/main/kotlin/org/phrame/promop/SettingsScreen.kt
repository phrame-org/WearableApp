package org.phrame.promop

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch

/** Settings: the account, and Garmin, Oura and WHOOP connected to Promop directly. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel) {
    // The consent page is a screen of its own, not a dialog: pages that size themselves to the
    // viewport (Garmin's does) collapse to nothing in a web view whose height is not fixed.
    vm.consent?.let { (s, url, cookies) -> ConsentScreen(vm, s, url, cookies); return }
    BackHandler { vm.settingsOpen = false }
    LaunchedEffect(Unit) { vm.refreshServices(); vm.refreshAi() }
    var confirm by remember { mutableStateOf<Service?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = {
            TextButton({ vm.settingsOpen = false }) { Text("Back") }
        })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text("Account", style = MaterialTheme.typography.titleMedium)
                Text(listOfNotNull(vm.accountEmail, vm.baseUrl?.removePrefix("https://")).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall)
            }
            if (vm.ai.available) item { AiConsentCard(vm) }
            item { Text("Connect a wearable", style = MaterialTheme.typography.titleMedium) }
            items(Service.values().toList()) { s ->
                val st = vm.services[s] ?: ConnectionStatus()
                val busy = s in vm.serviceBusy
                Card {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.label, style = MaterialTheme.typography.titleMedium)
                        Text(s.blurb, style = MaterialTheme.typography.bodySmall)
                        when {
                            !st.configured -> Text("${s.label} is not set up on this server.", style = MaterialTheme.typography.bodySmall)
                            st.connected -> {
                                Text("Connected", color = MaterialTheme.colorScheme.primary)
                                Text(st.lastSyncLine() ?: "Nothing has been received yet.",
                                    style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (s.hasSync) Button(enabled = !busy, onClick = { vm.syncService(s) }) { Text("Sync now") }
                                    // Garmin sends only new days by itself; past days are read with the patient's own key.
                                    if (!s.hasSync) Button(enabled = !busy, onClick = { vm.openGarminHistory() }) { Text("Full sync") }
                                    OutlinedButton(enabled = !busy, onClick = { confirm = s }) { Text("Disconnect") }
                                }
                            }
                            else -> Button(enabled = !busy, onClick = { vm.connectService(s) }) { Text("Connect ${s.label}") }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        vm.serviceMessage[s]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            item { HealthConnectCard(vm) }
            item {
                TextButton({ confirmSignOut = true }) { Text("Sign out") }
            }
            item {
                Text("Permanently deletes your PHRAME account and the health data stored with it. This cannot be undone.",
                    style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !vm.working, onClick = { confirmDelete = true }) {
                    Text("Delete account", color = MaterialTheme.colorScheme.error)
                }
                if (vm.error.isNotEmpty()) Text(vm.error, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (vm.historyOpen) GarminHistoryDialog(vm)
    if (confirmSignOut) {
        AlertDialog(onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = { Text("This phone stops sending data until you sign in again. Data already sent stays in your record.") },
            confirmButton = { TextButton({ confirmSignOut = false; vm.settingsOpen = false; vm.signOut() }) { Text("Sign out") } },
            dismissButton = { TextButton({ confirmSignOut = false }) { Text("Cancel") } })
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            title = { Text("Delete your account?") },
            text = { Text("Your account and all its health data will be deleted. This cannot be undone.") },
            confirmButton = { TextButton({ confirmDelete = false; vm.deleteAccount() }) {
                Text("Delete account", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } })
    }
    confirm?.let { s ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text("Disconnect ${s.label}?") },
            text = { Text("Data already received stays in your record.") },
            confirmButton = { TextButton({ confirm = null; vm.disconnectService(s) }) { Text("Disconnect") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
}

/**
 * The switch for the AI-written summaries and workout tips. Turning it on shows what will be sent and
 * needs a confirmation; turning it off takes effect at once.
 */
@Composable
private fun AiConsentCard(vm: AppViewModel) {
    var confirming by remember { mutableStateOf(false) }
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // One control for a screen reader: the label and the switch together.
            Row(Modifier.fillMaxWidth().toggleable(value = vm.ai.granted, enabled = !vm.ai.saving, role = Role.Switch,
                onValueChange = { on -> if (on) confirming = true else vm.setAiConsent(false) }),
                verticalAlignment = Alignment.CenterVertically) {
                Text(AiDisclosure.TITLE, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Switch(checked = vm.ai.granted, onCheckedChange = null, enabled = !vm.ai.saving)
            }
            Text("Written by Claude, an AI model from Anthropic. Off unless you turn it on.",
                style = MaterialTheme.typography.bodySmall)
            TextButton({ links.openUri(AiDisclosure.PRIVACY_POLICY) }) { Text("Privacy policy") }
            if (vm.ai.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (vm.ai.error.isNotEmpty()) Text(vm.ai.error, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error)
        }
    }
    if (confirming) {
        AlertDialog(onDismissRequest = { confirming = false },
            title = { Text(AiDisclosure.TITLE) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(AiDisclosure.INTRO)
                    Text("What is sent to Anthropic", style = MaterialTheme.typography.titleSmall)
                    AiDisclosure.SENT.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    Text(AiDisclosure.NOT_SENT, style = MaterialTheme.typography.bodySmall)
                    Text(AiDisclosure.INSTRUCTIONS, style = MaterialTheme.typography.bodySmall)
                    Text(AiDisclosure.WHY, style = MaterialTheme.typography.bodySmall)
                    TextButton({ links.openUri(AiDisclosure.PRIVACY_POLICY) }) { Text("Privacy policy") }
                }
            },
            confirmButton = { TextButton({ confirming = false; vm.setAiConsent(true) }) { Text("Turn on") } },
            dismissButton = { TextButton({ confirming = false }) { Text("Cancel") } })
    }
}

/**
 * Promop's consent flow in a web view that carries this app's session cookie: Promop finishes the
 * connection only for the browser that holds the session, then sends it back to `/?garmin=…`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ConsentScreen(vm: AppViewModel, service: Service, url: String, cookies: List<String>) {
    val base = vm.baseUrl ?: return
    BackHandler { vm.cancelConsent() }
    run {
        Surface(Modifier.fillMaxSize()) {
            Column {
                var problem by remember { mutableStateOf("") }
                if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
                TopAppBar(title = { Text("Connect ${service.label}") }, navigationIcon = {
                    TextButton({ vm.cancelConsent() }) { Text("Cancel") }
                })
                AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(false)
                        // Garmin's sign-in runs in an embedded frame on another host, which needs
                        // third-party cookies; and some login pages refuse the "; wv" web-view marker.
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            cookies.forEach { setCookie(base, it) }
                            flush()
                        }
                        var finished = false
                        webViewClient = object : WebViewClient() {
                            private fun check(u: String): Boolean {
                                val outcome = ConnectOutcome.parse(u, base, service) ?: return false
                                if (!finished) { finished = true; vm.consentFinished(service, outcome) }
                                return true
                            }
                            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = check(r.url.toString())
                            override fun onPageStarted(v: WebView, u: String, f: Bitmap?) { check(u) }
                            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: android.webkit.WebResourceError) {
                                if (r.isForMainFrame) problem = "The page could not load: ${e.description}"
                            }
                            override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, e: android.webkit.WebResourceResponse) {
                                if (r.isForMainFrame && e.statusCode >= 400) problem = "${service.label} answered ${e.statusCode}."
                            }
                        }
                        loadUrl(url)
                    }
                })
            }
        }
    }
}

@Composable
fun HealthConnectCard(vm: AppViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    ) { _ -> scope.launch { vm.healthPermissionSheetClosed() } }
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Health Connect (backup)", style = MaterialTheme.typography.titleMedium)
            when (vm.healthAvailability) {
                HealthConnect.Availability.READY -> {
                    Text("A backup source: it misses much of what Garmin, Oura and WHOOP record, so connect those above first. Sends the last 30 days of steps, sleep, heart rate and more that your watch and apps put in Health Connect.",
                        style = MaterialTheme.typography.bodySmall)
                    Button(enabled = vm.health != HealthState.SYNCING, onClick = {
                        scope.launch {
                            val hc = HealthConnect(context)
                            // Also for someone who allowed the core reads before Distance and Heart rate existed:
                            // asked once, then left alone if refused.
                            if (vm.needsHealthPermissionSheet()) ask.launch(hc.toRequest) else vm.syncHealth()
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

/** Past Garmin days: read through the patient's own Garmin Connect Personal API key, as Promop's website does. */
@Composable
private fun GarminHistoryDialog(vm: AppViewModel) {
    val key = vm.historyDialog
    var apiKey by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(false) }
    var days by remember { mutableStateOf(90) }
    AlertDialog(
        onDismissRequest = { vm.closeGarminHistory() },
        title = { Text("Full Garmin sync") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Garmin sends only new readings by itself. To bring in past days, Promop reads them from " +
                    "Garmin Connect with your own Personal API key, the same key Promop's website asks for.",
                    style = MaterialTheme.typography.bodySmall)
                if (key?.saved == true) {
                    Text("A key is saved on Promop (encrypted). Leave the box empty to use it.", style = MaterialTheme.typography.bodySmall)
                    TextButton({ vm.forgetGarminKey() }) { Text("Forget the saved key") }
                }
                OutlinedTextField(
                    value = apiKey, onValueChange = { apiKey = it }, singleLine = true,
                    label = { Text("Garmin Connect Personal API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
                    modifier = Modifier.fillMaxWidth())
                if (key?.canSave == true && apiKey.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Switch(checked = remember, onCheckedChange = { remember = it })
                        Text("Remember this key on Promop (stored encrypted)", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(7, 30, 90).forEach { d ->
                        FilterChip(selected = days == d, onClick = { days = d }, label = { Text("$d days") })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = apiKey.isNotBlank() || key?.saved == true,
                onClick = { vm.syncGarminHistory(apiKey, remember && apiKey.isNotBlank(), days) }) { Text("Sync") }
        },
        dismissButton = { TextButton({ vm.closeGarminHistory() }) { Text("Cancel") } })
}
