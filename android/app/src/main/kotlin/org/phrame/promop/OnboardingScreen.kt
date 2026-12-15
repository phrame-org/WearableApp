package org.phrame.promop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** Server, then an account (new or existing, either way with a patient record), then the wearable. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(vm: AppViewModel) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var given by remember { mutableStateOf("") }
    var family by remember { mutableStateOf("") }
    // The provider's own consent page, shown in the app: no browser, no website.
    vm.consent?.let { (s, url, cookies) -> ConsentScreen(vm, s, url, cookies); return }

    Scaffold(topBar = { TopAppBar(title = { Text("Welcome to PHRAME") }) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (vm.step) {
                Step.SERVER -> {
                    Text("Promop server", style = MaterialTheme.typography.titleMedium)
                    Text("Most people use the default. If your clinic or study runs its own Promop, enter its address.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(vm.host, { vm.host = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Address") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    if (PromopApi.normalized(vm.host) != PromopApi.DEFAULT_HOST) {
                        TextButton({ vm.useDefaultHost() }) { Text("Use promop.phrame.org") }
                    }
                    Button({ vm.chooseServer() }, enabled = PromopApi.normalized(vm.host) != null && !vm.working) { Text("Continue") }
                }
                Step.ACCOUNT -> {
                    Text("on ${vm.baseUrl ?: vm.host}", style = MaterialTheme.typography.bodySmall)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(vm.creating, { vm.creating = true }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("New account") }
                        SegmentedButton(!vm.creating, { vm.creating = false }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("I have an account") }
                    }
                    Text(if (vm.creating) "Creating an account also creates your patient record on this server."
                    else "If your account does not have a patient record yet, one is created now.",
                        style = MaterialTheme.typography.bodySmall)
                    if (vm.creating) {
                        OutlinedTextField(given, { given = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("First name") })
                        OutlinedTextField(family, { family = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Last name") })
                    }
                    OutlinedTextField(vm.email, { vm.email = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Email") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Password") },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    if (vm.creating) {
                        OutlinedTextField(confirm, { confirm = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Confirm password") },
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            isError = confirm.isNotEmpty() && confirm != password,
                            supportingText = { if (confirm.isNotEmpty() && confirm != password) Text("Passwords do not match") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(showPassword, { showPassword = it }); Text("Show password")
                    }
                    if (vm.creating && vm.orgs.size > 1) {
                        Text("Organization", style = MaterialTheme.typography.labelLarge)
                        vm.orgs.forEach { o ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(vm.org == o, { vm.org = o }); Text(o.name)
                            }
                        }
                    }
                    Button({ vm.submitAccount(password, given, family); }, enabled = vm.email.isNotBlank() && password.isNotEmpty() && !vm.working &&
                        (!vm.creating || confirm == password)) {
                        Text(if (vm.creating) "Create account" else "Sign in")
                    }
                    if (!vm.creating) {
                        TextButton({ vm.forgotPassword() }, enabled = vm.email.isNotBlank() && !vm.working) { Text("Forgot password?") }
                    }
                    TextButton({ vm.go(Step.SERVER) }) { Text("Change server") }
                }
                Step.DEVICE -> {
                    Text("Which wearable do you have?", style = MaterialTheme.typography.titleMedium)
                    Text("You can connect more than one later.", style = MaterialTheme.typography.bodySmall)
                    Wearable.values().forEach { w ->
                        OutlinedButton({ vm.pickWearable(w) }, Modifier.fillMaxWidth(), enabled = !vm.working) { Text(w.label) }
                    }
                }
                Step.GUIDE, Step.CONNECTED -> {
                    val w = vm.wearable
                    val service = when (w) {
                        Wearable.GARMIN -> Service.GARMIN
                        Wearable.OURA -> Service.OURA
                        Wearable.WHOOP -> Service.WHOOP
                        else -> null
                    }
                    if (service != null && w != null) {
                        LaunchedEffect(service) { vm.refreshServices() }
                        val st = vm.services[service] ?: ConnectionStatus()
                        val busy = service in vm.serviceBusy
                        Text(w.label, style = MaterialTheme.typography.titleMedium)
                        Text("You sign in to your ${service.label} account and approve sharing on ${service.label}'s own page, shown right here in the app. You need your ${service.label} email and password. This takes a minute and has to be done once; your data then keeps arriving by itself.")
                        when {
                            !st.configured -> Text("${service.label} is not set up on this server.", style = MaterialTheme.typography.bodySmall)
                            st.connected -> Text("${service.label} is connected", color = MaterialTheme.colorScheme.primary)
                            else -> Button(enabled = !busy, onClick = { vm.connectService(service) }) { Text("Connect ${service.label}") }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        vm.serviceMessage[service]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    } else {
                        Text("Android phone", style = MaterialTheme.typography.titleMedium)
                        Text("This phone's Health Connect can send your steps, sleep, heart rate and more. You choose what to share.")
                        HealthConnectCard(vm)
                    }
                    Button({ vm.finishOnboarding() }, enabled = !vm.working) { Text("Done") }
                    TextButton({ vm.go(Step.DEVICE) }) { Text("Back") }
                }
            }
            if (vm.working) CircularProgressIndicator()
            if (vm.error.isNotEmpty()) Text(vm.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (vm.notice.isNotEmpty()) Text(vm.notice, style = MaterialTheme.typography.bodySmall)
        }
    }
}
