package org.phrame.promop

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
    LaunchedEffect(Unit) { vm.refreshServices() }
    var confirm by remember { mutableStateOf<Service?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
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
                                Text(st.lastSyncAt?.let { "Last sync $it" } ?: "Nothing has been received yet.",
                                    style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (s.hasSync) Button(enabled = !busy, onClick = { vm.syncService(s) }) { Text("Sync now") }
                                    // Garmin sends only new days by itself; this asks it for the past 90.
                                    if (!s.hasSync) Button(enabled = !busy, onClick = { vm.fullSync(s) }) { Text("Full sync") }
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
                TextButton({ vm.settingsOpen = false; vm.signOut() }) { Text("Sign out") }
            }
            item {
                Text("Delete account", style = MaterialTheme.typography.titleMedium)
                Text("Permanently deletes your account and the data PHRAME holds for it. This cannot be undone.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled = !vm.deleting, onClick = { confirmDelete = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text("Delete account")
                }
                if (vm.deleting) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                vm.deleteError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            title = { Text("Delete your account?") },
            text = { Text("This permanently deletes your account and its data on the server, and signs you out. It cannot be undone.") },
            confirmButton = { TextButton({ confirmDelete = false; vm.deleteAccount() }) {
                Text("Delete", color = MaterialTheme.colorScheme.error) } },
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
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    ) { granted -> if (granted.containsAll(HealthConnect.PERMISSIONS)) vm.syncHealth() else vm.healthPermissionDenied() }
    val scope = rememberCoroutineScope()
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

