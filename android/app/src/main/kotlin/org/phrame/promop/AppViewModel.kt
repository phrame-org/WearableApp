package org.phrame.promop

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class HealthState { IDLE, NEEDS_PERMISSION, SYNCING, DONE, FAILED }
enum class Step { SERVER, ACCOUNT, DEVICE, GUIDE, CONNECTED }
enum class Wearable(val label: String, val provider: String?) {
    GARMIN("Garmin", "Garmin"), OURA("Oura Ring", "Oura"), WHOOP("WHOOP", "WHOOP"),
    HEALTH_CONNECT("Android phone (Health Connect)", null), NONE("I don't have one yet", null),
}

/** All the app's state in one place: onboarding, the account, and what the Wearables tab shows. */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store: Store = PrefsStore(app)
    private val api = PromopApi(store)

    var onboarded by mutableStateOf(store.onboarded && store.userId != null); private set
    var step by mutableStateOf(Step.SERVER); private set
    var host by mutableStateOf(store.host)
    var orgs by mutableStateOf<List<Organization>>(emptyList()); private set
    var org by mutableStateOf<Organization?>(null)
    var creating by mutableStateOf(true)
    var wearable by mutableStateOf<Wearable?>(null); private set
    var working by mutableStateOf(false); private set
    var error by mutableStateOf(""); private set
    var notice by mutableStateOf(""); private set
    var email by mutableStateOf(store.email.orEmpty())

    var summary by mutableStateOf<Summary?>(null); private set
    var notes by mutableStateOf<Map<String, Note>>(emptyMap()); private set
    var workouts by mutableStateOf<List<Workout>>(emptyList()); private set
    var workoutsError by mutableStateOf(""); private set
    /** The AI tips about the workouts, when the server wrote some. */
    var workoutTips by mutableStateOf<WorkoutInsights?>(null); private set
    private var tipsJob: kotlinx.coroutines.Job? = null
    var loadError by mutableStateOf(""); private set
    var loading by mutableStateOf(false); private set

    var health by mutableStateOf(HealthState.IDLE); private set
    var healthMessage by mutableStateOf(""); private set
    private val healthConnect = HealthConnect(app)
    val healthAvailability get() = healthConnect.availability

    var settingsOpen by mutableStateOf(false)
    var services by mutableStateOf<Map<Service, ConnectionStatus>>(emptyMap()); private set
    var serviceMessage by mutableStateOf<Map<Service, String>>(emptyMap()); private set
    var serviceBusy by mutableStateOf<Set<Service>>(emptySet()); private set
    /** The consent page being shown in the web view, with the cookies it needs. */
    var consent by mutableStateOf<Triple<Service, String, List<String>>?>(null); private set

    private fun say(s: Service, text: String?) {
        serviceMessage = if (text == null) serviceMessage - s else serviceMessage + (s to text)
    }
    private fun busy(s: Service, on: Boolean) { serviceBusy = if (on) serviceBusy + s else serviceBusy - s }

    fun refreshServices() {
        val base = baseUrl ?: return
        viewModelScope.launch {
            Service.values().forEach { s ->
                try { services = services + (s to api.connection(base, s)) } catch (_: ApiException) {}
            }
        }
    }

    fun connectService(s: Service) {
        val base = baseUrl ?: return
        viewModelScope.launch {
            busy(s, true); say(s, null)
            try { consent = Triple(s, api.startConnect(base, s), api.sessionCookies(base)) }
            catch (e: ApiException) { say(s, e.message) } finally { busy(s, false) }
        }
    }

    fun cancelConsent() { consent = null }

    fun consentFinished(s: Service, outcome: ConnectOutcome) {
        consent = null; say(s, outcome.message(s)); refreshServices()
        // Oura and WHOOP read their days when asked: do it now, so the main page has data.
        if (outcome == ConnectOutcome.CONNECTED && s.hasSync) syncService(s)
    }

    fun disconnectService(s: Service) {
        val base = baseUrl ?: return
        viewModelScope.launch {
            busy(s, true)
            try {
                say(s, if (api.disconnect(base, s)) "Your ${s.label} account is disconnected. ${s.label} has been told to stop sending data."
                    else "Your ${s.label} account is disconnected here, but ${s.label} could not be told. Remove the app in ${s.label} to stop it sending.")
                refreshServices()
            } catch (e: ApiException) { say(s, e.message) } finally { busy(s, false) }
        }
    }

    /** The Garmin history dialog: null while closed, else what Promop says about a saved key (null until it answers). */
    var historyDialog by mutableStateOf<GarminKey?>(null); private set
    var historyOpen by mutableStateOf(false); private set

    fun openGarminHistory() {
        val base = baseUrl ?: return
        historyOpen = true; historyDialog = null
        viewModelScope.launch {
            historyDialog = try { api.garminKey(base) } catch (e: ApiException) { GarminKey() }
        }
    }

    fun closeGarminHistory() { historyOpen = false }

    fun forgetGarminKey() {
        val base = baseUrl ?: return
        viewModelScope.launch {
            historyDialog = try { api.garminKey(base, forget = true) } catch (e: ApiException) { historyDialog }
        }
    }

    /** Read [days] of Garmin history through the patient's own key (blank: the one Promop saved). */
    fun syncGarminHistory(apiKey: String, remember: Boolean, days: Int) {
        val base = baseUrl ?: return
        historyOpen = false
        val s = Service.GARMIN
        viewModelScope.launch {
            busy(s, true); say(s, "Reading $days days from Garmin Connect. This can take a minute or two.")
            try { say(s, api.garminHistory(base, apiKey, remember, days)); refreshServices(); load() }
            catch (e: ApiException) { say(s, e.message) } finally { busy(s, false) }
        }
    }

    fun syncService(s: Service) {
        val base = baseUrl ?: return
        viewModelScope.launch {
            busy(s, true)
            try { say(s, api.syncService(base, s)); refreshServices(); load() }
            catch (e: ApiException) { say(s, e.message) } finally { busy(s, false) }
        }
    }

    val accountEmail get() = store.email
    val baseUrl get() = PromopApi.normalized(host)

    private fun work(block: suspend () -> Unit) = viewModelScope.launch {
        working = true; error = ""
        try { block() } catch (e: ApiException) { error = e.message.orEmpty() } finally { working = false }
    }

    fun go(s: Step) { step = s; error = ""; notice = "" }
    fun useDefaultHost() { host = PromopApi.DEFAULT_HOST }

    fun chooseServer() {
        val base = baseUrl ?: kotlin.run { error = "That is not a valid address."; return }
        work {
            val found = api.organizations(base)
            host = base; store.host = base
            orgs = found; org = found.firstOrNull()
            go(Step.ACCOUNT)
        }
    }

    fun submitAccount(password: String, givenName: String, familyName: String) {
        val base = baseUrl ?: return
        val mail = email.trim().lowercase()
        work {
            if (creating) {
                val o = org ?: throw ApiException("This server is not accepting new accounts. Ask the organization for an invitation.")
                if (api.signUp(base, o, mail, password, givenName, familyName) == SignUpOutcome.VERIFY_EMAIL) {
                    creating = false
                    notice = "Account created. We emailed $mail: open the link in it, then sign in here."
                    return@work
                }
            }
            store.personId = api.signIn(base, mail, password)
            store.email = mail
            go(Step.DEVICE)
        }
    }

    fun forgotPassword() {
        val base = baseUrl ?: return
        val mail = email.trim().lowercase()
        work {
            api.requestPasswordReset(base, mail)
            notice = "If an account exists for $mail, Promop has emailed a link. Open it to choose a new password, then sign in here."
        }
    }

    fun pickWearable(w: Wearable) {
        wearable = w
        when (w) {
            Wearable.NONE -> finishOnboarding(connect = false)
            else -> go(Step.GUIDE)
        }
    }

    /** Makes a code for this account's record and redeems it, so this phone can read the summary. */
    fun finishOnboarding(connect: Boolean = true) {
        val base = baseUrl ?: return
        work {
            if (connect) api.redeem(base, api.makeCode(base))
            store.onboarded = true
            onboarded = true
            load()
        }
    }

    fun load() {
        val base = baseUrl ?: return
        viewModelScope.launch {
            loading = true; loadError = ""
            try {
                if (store.userId == null) api.redeem(base, api.makeCode(base))
                summary = api.summary(base)
                // The activity list and the notes are extras: a failure of either leaves the tiles alone,
                // and the two are asked for together, not one after the other.
                coroutineScope {
                    // Each side catches its own failure (never a cancellation), so one cannot cancel the other.
                    val w = async {
                        try { api.workouts(base) to "" }
                        catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e }
                        catch (e: Exception) { workouts to (e.message ?: "Could not load workouts.") }
                    }
                    val n = async {
                        store.personId?.let { id ->
                            try { api.notes(base, id) }
                            catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e }
                            catch (_: Exception) { emptyMap() }
                        }
                    }
                    val (list, err) = w.await()
                    workouts = list; workoutsError = err
                    loadWorkoutTips(base)
                    n.await()?.let { notes = it }
                }
            } catch (e: ApiException) { loadError = e.message.orEmpty() } finally { loading = false }
        }
    }

    /**
     * The workout tips, asked for when the list has a workout. They load apart from the rest, so a note the
     * server is still writing (it is asked again for up to 18 s) never holds the refresh, and a failure shows
     * nothing and leaves the list alone.
     */
    private fun loadWorkoutTips(base: String) {
        tipsJob?.cancel()
        val who = store.userId
        val hasWorkouts = workouts.isNotEmpty()
        tipsJob = viewModelScope.launch {
            loadWorkoutInsights(hasWorkouts, workoutTips,
                // An answer for the account that asked, never for one signed in since.
                fetch = { api.workoutInsights(base).takeIf { store.userId == who } },
                show = { workoutTips = it })
        }
    }

    /** Tips from one account never show for another. */
    private fun clearWorkoutTips() { tipsJob?.cancel(); workoutTips = null }

    /** Whether to show the Health Connect permission sheet: a core permission is missing, or the optional
     *  Distance and Heart rate ones are and have not been asked for yet. Asking is remembered, so a refusal sticks. */
    suspend fun needsHealthPermissionSheet(): Boolean =
        needsPermissionSheet(healthConnect.hasAllPermissions(), healthConnect.optionalMissing(), store.askedOptionalPermissions)

    /** After the sheet is closed, by any answer (even Back): what is granted now decides, not the sheet's result. */
    suspend fun healthPermissionSheetClosed() {
        store.askedOptionalPermissions = true
        if (healthConnect.hasAllPermissions()) syncHealth() else healthPermissionDenied()
    }

    /** Reads the last 30 days from Health Connect and sends them to this phone's record. */
    fun syncHealth() {
        val base = baseUrl ?: return
        if (health == HealthState.SYNCING) return
        viewModelScope.launch {
            health = HealthState.SYNCING; healthMessage = ""
            try {
                if (store.userId == null) api.redeem(base, api.makeCode(base))
                val data = healthConnect.read()
                val bodies = HealthPayload.bodies(data.records, data.sleep, data.workouts)
                api.sync(base, bodies)
                HealthSyncWorker.schedule(getApplication())
                health = HealthState.DONE
                healthMessage = "Sent ${data.records.size + data.sleep.size + data.workouts.size} readings from Health Connect."
                load()
            } catch (e: ApiException) {
                health = HealthState.FAILED; healthMessage = e.message.orEmpty()
            } catch (e: SecurityException) {
                health = HealthState.NEEDS_PERMISSION; healthMessage = "Allow PHRAME to read Health Connect first."
            } catch (e: Exception) {
                health = HealthState.FAILED; healthMessage = "Health Connect could not be read: ${e.message}"
            }
        }
    }

    fun needHealthPermission() { health = HealthState.NEEDS_PERMISSION }
    fun healthPermissionDenied() { health = HealthState.FAILED; healthMessage = "Permission was not granted, so nothing was read." }

    /** Deletes the account on the server first; only when that works does this phone sign out. */
    fun deleteAccount() {
        val base = baseUrl ?: return
        viewModelScope.launch {
            working = true; error = ""
            try {
                api.deleteAccount(base)
                HealthSyncWorker.cancel(getApplication())
                summary = null; workouts = emptyList(); workoutsError = ""; notes = emptyMap(); onboarded = false; step = Step.SERVER; settingsOpen = false; services = emptyMap()
                clearWorkoutTips()
                email = ""
            } catch (e: ApiException) { error = e.message.orEmpty() } finally { working = false }
        }
    }

    fun signOut() {
        val base = baseUrl ?: return
        clearWorkoutTips()
        viewModelScope.launch {
            HealthSyncWorker.cancel(getApplication())
            api.signOut(base)
            summary = null; workouts = emptyList(); workoutsError = ""; notes = emptyMap(); onboarded = false; step = Step.SERVER; settingsOpen = false; services = emptyMap()
            clearWorkoutTips()
        }
    }
}
