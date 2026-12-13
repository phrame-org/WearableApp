package org.phrame.promop

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    val context = LocalContext.current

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
                    if (w?.provider != null) {
                        Text(w.label, style = MaterialTheme.typography.titleMedium)
                        Text("${w.provider} connects to Promop from its own website, where you sign in to your ${w.provider} account and approve sharing. You need your ${w.provider} email and password. Promop then keeps your data up to date.")
                        Text("1. Open Promop in your browser and sign in with the account you just used.\n2. Go to the Wearables tab and choose Connect ${w.provider}.\n3. Approve sharing on ${w.provider}'s page.\n4. Come back here and tap Done.")
                        Button({ vm.baseUrl?.let { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) } }) { Text("Open Promop") }
                    } else {
                        Text("Android phone", style = MaterialTheme.typography.titleMedium)
                        Text("Sending data from this phone's Health Connect is not in this version yet. You can still see everything that Garmin, Oura or WHOOP send to Promop, in the next screen.")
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
