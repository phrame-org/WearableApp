package org.phrame.promop

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class HealthState { IDLE, NEEDS_PERMISSION, SYNCING, DONE, FAILED }
enum class Step { SERVER, ACCOUNT, DEVICE, GUIDE, CONNECTED }
enum class Wearable(val label: String, val provider: String?) {
    GARMIN("Garmin", "Garmin"), OURA("Oura Ring", "Oura"), WHOOP("WHOOP", "WHOOP"),
    HEALTH_CONNECT("Android phone (Health Connect)", null), NONE("I don't have one yet", null),
}

/** How long Promop is given to work the 30-day figures out again after a sync stored something. */
private const val DERIVE_WAIT_MS = 5_000L

/** Opening the app reads Health Connect again only when the last read is at least this old. */
private const val HEALTH_REREAD_MS = 5 * 60_000L

/** Whether it is time to read Health Connect again; [lastRead] is 0 when it has not been read. */
fun healthReadDue(lastRead: Long, now: Long): Boolean = lastRead == 0L || now - lastRead >= HEALTH_REREAD_MS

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
    /** Whether the member has the AI summaries and tips on: off until turned on, and nothing is asked for while off. */
    val ai = AiConsentModel(
        account = { store.userId?.let { "$host|$it" } },
        read = { baseUrl?.let { api.aiConsent(it) } ?: AiConsentRead.Failed },
        write = { api.setAiConsent(baseUrl ?: throw ApiException("That is not a valid address."), it) },
    )

    /**
     * The tips load apart from the rest, so a note the server is still writing never holds the refresh: the
     * server can hold each of the four requests for up to 12 s, with 6 s between them, so the asking can last
     * about a minute. A failure shows nothing and leaves the list alone.
     */
    private val tips = WorkoutTipsLoader(viewModelScope, { store.userId },
        { if (ai.granted) api.workoutInsights(it) else null }) { workoutTips = it }
    var loadError by mutableStateOf(""); private set
    var loading by mutableStateOf(false); private set
    /** Why Refresh could not read the connected accounts, when it could not. */
    var refreshNote by mutableStateOf(""); private set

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
        viewModelScope.launch { readServices(base) }
    }

    /** Asks Promop about each account. False when it refused them all as not signed in (the web session has lapsed). */
    private suspend fun readServices(base: String): Boolean {
        var refused = 0
        Service.values().forEach { s ->
            try { services = services + (s to api.connection(base, s)) }
            catch (e: ApiException) { if (e.code == 401 || e.code == 403) refused++ }
        }
        return refused < Service.values().size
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
            // Promop works the figures out again before it answers this one, so one reading is enough.
            try { say(s, api.garminHistory(base, apiKey, remember, days).message); refreshServices(); load() }
            catch (e: ApiException) { say(s, e.message) } finally { busy(s, false) }
        }
    }

    fun syncService(s: Service) {
        val base = baseUrl ?: return
        viewModelScope.launch {
            busy(s, true)
            val changed = try { api.syncService(base, s).also { say(s, it.message) }.changed }
                catch (e: ApiException) { say(s, e.message); null } finally { busy(s, false) }
            if (changed != null) {
                refreshServices()
                whileLoading { readAfterSync(base, changed) }
            }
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
            refresh()
        }
    }

    /** How many reads are under way: `loading` is on while any is, so one ending does not hide another. */
    private var loads = 0
    private suspend fun whileLoading(block: suspend () -> Unit) {
        loads++; loading = true
        try { block() } finally { if (--loads == 0) loading = false }
    }

    /** Shows what Promop has now. */
    fun load() {
        val base = baseUrl ?: return
        viewModelScope.launch { whileLoading { read(base) } }
    }

    private var refreshJob: Job? = null

    private val healthSend = Mutex()
    private var lastHealthRead = 0L

    /**
     * Sends the last few days of Health Connect data while the app is open, so a workout just recorded is
     * there without a button. True when it was sent. It says nothing when it cannot: the Health Connect
     * section in Settings does that, and the background worker tries again.
     */
    private suspend fun sendRecentHealth(base: String, force: Boolean): Boolean = healthSend.withLock {
        val now = SystemClock.elapsedRealtime()
        if (!store.onboarded || store.userId == null || (!force && !healthReadDue(lastHealthRead, now))) return@withLock false
        try {
            if (healthConnect.availability != HealthConnect.Availability.READY || !healthConnect.hasAllPermissions()) return@withLock false
            val data = healthConnect.read(days = HealthSyncWorker.DAYS)
            api.sync(base, HealthPayload.bodies(data.records, data.sleep, data.workouts))
            lastHealthRead = now
            HealthSyncWorker.schedule(getApplication())
            true
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /** Each time the app comes to the front. */
    fun autoSync() {
        val base = baseUrl ?: return
        viewModelScope.launch { if (sendRecentHealth(base, force = false)) readAfterSync(base, changed = true) }
    }

    /**
     * The Refresh button, and the first showing: shows what Promop has, then brings the record up to date
     * and shows that. Promop reads Oura only every few hours and WHOOP only when asked, and Garmin sends a
     * day when it chooses to, so re-reading the summary alone never brought today in. Each connected
     * account is asked for now. One at a time: a second tap while one runs does nothing.
     */
    fun refresh() {
        val base = baseUrl ?: return
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            whileLoading {
                refreshNote = ""
                read(base)   // at once: an account that is slow to answer must not hold what is already there
                if (sendRecentHealth(base, force = true)) readAfterSync(base, changed = true)
                // The accounts are read with the web session, which lapses; the summary needs only the phone's token.
                val signedIn = readServices(base)
                if (!signedIn && store.email != null) refreshNote = "Your connected devices were not read: the sign-in here has expired. Sign out and sign in again."
                if (!signedIn) return@whileLoading
                val pulled = api.pull(base, services.filterValues { it.connected }.keys)
                if (pulled.asked) {
                    // An account that answered was read just now, new values or not: the times moved.
                    readServices(base)
                    readAfterSync(base, pulled.changed)
                }
            }
        }
    }

    /** Another account is another record: a refresh under way for the last one stops, and its notes go. */
    private fun forgetRefresh() { refreshJob?.cancel(); refreshNote = ""; loadError = ""; lastHealthRead = 0L }

    /** Shows the record after a sync. Promop works the 30-day figures out again on a worker just after it
     *  stores new values, so when it did ([changed]) the record is read once more a little later. */
    private suspend fun readAfterSync(base: String, changed: Boolean) {
        read(base)
        if (changed) { delay(DERIVE_WAIT_MS); read(base) }
    }

    /** Reads the choice for the Settings screen, which may be opened before a first load has made the phone's token. */
    fun refreshAi() {
        val base = baseUrl ?: return
        viewModelScope.launch {
            try { if (store.userId == null) api.redeem(base, api.makeCode(base)) } catch (_: ApiException) {}
            ai.refresh()
        }
    }

    /** The member's switch. Off removes what is shown at once; on loads the summaries and tips. */
    fun setAiConsent(on: Boolean) {
        val base = baseUrl ?: return
        if (!on) dropAiText()
        viewModelScope.launch {
            ai.set(on)
            // Also after a turn-off that was not saved: it is still on, so the text comes back.
            if (ai.granted) loadAiText(base)
        }
    }

    private fun dropAiText() { tips.clear(); notes = emptyMap() }

    /** The section notes and workout tips, only while the AI features are on: otherwise neither is asked for or kept. */
    private suspend fun loadAiText(base: String) {
        if (!ai.granted) { dropAiText(); return }
        tips.load(base, hasWorkouts = workouts.isNotEmpty())   // asked for only when there is a workout
        val id = store.personId ?: return
        val fresh = try { api.notes(base, id) }
        catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e }
        catch (_: Exception) { emptyMap() }
        if (ai.granted) notes = fresh   // switched off while asking: dropped
    }

    /** Reads the summary, then the workouts and notes; a failure is shown, not thrown. */
    private suspend fun read(base: String) {
        loadError = ""
        try {
            if (store.userId == null) api.redeem(base, api.makeCode(base))
            summary = api.summary(base)
            // The activity list and the AI text are extras: a failure of either leaves the tiles alone.
            // The AI choice is read while the workouts are.
            coroutineScope {
                // Each side catches its own failure (never a cancellation), so one cannot cancel the other.
                val w = async {
                    try { api.workouts(base) to "" }
                    catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e }
                    catch (e: Exception) { workouts to (e.message ?: "Could not load workouts.") }
                }
                launch { ai.refresh() }
                val (list, err) = w.await()
                workouts = list; workoutsError = err
            }
            loadAiText(base)
        } catch (e: ApiException) { loadError = e.message.orEmpty() }
    }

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
                tips.clear(); ai.reset(); forgetRefresh()   // tips and notes from one account never show for another
                email = ""
            } catch (e: ApiException) { error = e.message.orEmpty() } finally { working = false }
        }
    }

    fun signOut() {
        val base = baseUrl ?: return
        tips.clear(); ai.reset(); forgetRefresh()   // tips and notes from one account never show for another
        viewModelScope.launch {
            HealthSyncWorker.cancel(getApplication())
            api.signOut(base)
            summary = null; workouts = emptyList(); workoutsError = ""; notes = emptyMap(); onboarded = false; step = Step.SERVER; settingsOpen = false; services = emptyMap()
            tips.clear(); forgetRefresh()   // tips and notes from one account never show for another
        }
    }
}
