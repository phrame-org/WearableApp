package org.phrame.promop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class ApiException(message: String, val code: Int = 0) : Exception(message)

data class Organization(val name: String, val slug: String)
enum class SignUpOutcome { VERIFY_EMAIL, READY }
data class Note(val summary: String, val recommendations: List<String>)

/** Keeps the session cookie Promop sets at sign-in, across launches. */
class StoreCookieJar(private val store: Store) : CookieJar {
    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val kept = load().filterNot { old -> cookies.any { it.name == old.name && it.domain == old.domain } }
        val all = (kept + cookies).filter { it.expiresAt > System.currentTimeMillis() }
        store.cookies = JSONArray(all.map { it.toString() + "|" + url }).toString()
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> = load().filter { it.matches(url) }

    private fun load(): List<Cookie> {
        val raw = store.cookies ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val (c, u) = arr.getString(i).split("|", limit = 2)
                u.toHttpUrlOrNull()?.let { Cookie.parse(it, c) }
            }.filter { it.expiresAt > System.currentTimeMillis() }
        } catch (_: Exception) { emptyList() }
    }
}

/**
 * Talks to a Promop server: sign up, sign in (a session cookie), a code for this phone's
 * record, the 30-day summary (with the phone's own token) and the written recommendations
 * (with the session). The same calls the iOS app makes; see docs/api.md.
 */
/** What a sync brought: the sentence for the screen, and whether Promop stored anything new. */
/** What a Refresh did: whether any account answered ([asked]), and whether one stored something new. */
data class Pulled(val asked: Boolean, val changed: Boolean)

data class Synced(val message: String, val changed: Boolean)

class PromopApi(private val store: Store, client: OkHttpClient? = null,
                private val now: () -> Long = System::currentTimeMillis) {
    private val http = (client ?: OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build())
        .newBuilder().cookieJar(StoreCookieJar(store)).build()

    private class Reply(val code: Int, val body: String) {
        fun json(): JSONObject? = try { JSONObject(body) } catch (_: Exception) { null }
        fun array(): JSONArray? = try { JSONArray(body) } catch (_: Exception) { null }
    }

    private suspend fun send(
        base: String, path: String, method: String = "GET", body: JSONObject? = null, bearer: String? = null,
        readSeconds: Long? = null,
    ): Reply = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(base + path).header("Accept", "application/json")
        if (bearer != null) b.header("Authorization", "Bearer $bearer")
        if (body != null) b.method(method.ifEmpty { "POST" }, body.toString().toRequestBody("application/json".toMediaType()))
        else b.method(method, null)
        try {
            val client = if (readSeconds == null) http else http.newBuilder().readTimeout(readSeconds, TimeUnit.SECONDS).build()
            client.newCall(b.build()).execute().use { Reply(it.code, it.body?.string().orEmpty()) }
        } catch (e: java.io.IOException) {
            throw ApiException("Could not reach ${base.toHttpUrlOrNull()?.host ?: base}: ${e.message}")
        }
    }

    // Server

    suspend fun organizations(base: String): List<Organization> {
        val r = send(base, "/api/v1/orgs/signup-directory/")
        val arr = r.array()
        if (r.code != 200 || arr == null) throw ApiException("That address did not answer like a Promop server (${r.code}).")
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .map { Organization(it.getString("name"), it.getString("slug")) }
    }

    // Account

    suspend fun signUp(
        base: String, org: Organization, email: String, password: String, givenName: String, familyName: String,
    ): SignUpOutcome {
        val r = send(base, "/api/v1/orgs/${org.slug}/patient-signup/", "POST", JSONObject()
            .put("email", email).put("password", password).put("given_name", givenName)
            .put("family_name", familyName).put("own_app", true))
        if (r.code != 200 && r.code != 201) throw ApiException(failure(r.body, r.code), r.code)
        return if (r.json()?.optBoolean("email_verification_required") == true) SignUpOutcome.VERIFY_EMAIL
        else SignUpOutcome.READY
    }

    /** Signs in, then asks for the patient record (Promop makes one if the account has none). */
    suspend fun signIn(base: String, email: String, password: String): Int {
        val r = send(base, "/api/v1/auth/login/", "POST",
            JSONObject().put("username", email).put("password", password).put("own_app", true))
        if (r.code != 200) {
            throw ApiException(if (r.code == 401) "Email or password is not right." else failure(r.body, r.code), r.code)
        }
        val u = send(base, "/api/v1/user/")
        if (u.code != 200) throw ApiException(failure(u.body, u.code), u.code)
        val user = u.json()?.optJSONObject("user")
        // Staff accounts have no `person_id`, but may have their own patient record.
        val key = listOf("own_patient_person_id", "person_id").firstOrNull { user != null && user.has(it) && !user.isNull(it) }
        if (user == null || key == null) {
            throw ApiException("This account is for clinical staff and has no patient record to attach a phone to.")
        }
        return user.getInt(key)
    }

    /** Asks Promop to email a reset link; it answers the same whether or not the address has an account. */
    suspend fun requestPasswordReset(base: String, email: String) {
        val r = send(base, "/api/v1/auth/request-reset/", "POST", JSONObject().put("email", email))
        if (r.code != 200) throw ApiException(failure(r.body, r.code), r.code)
    }

    /** A one-time code for the signed-in member's own record. */
    suspend fun makeCode(base: String): String {
        val r = send(base, "/api/v1/open-wearables/invitation-code/", "POST",
            JSONObject().put("time_zone", TimeZone.getDefault().id))
        val code = r.json()?.optString("code").orEmpty()
        if (r.code != 201 || code.isEmpty()) {
            throw ApiException(if (r.code == 401 || r.code == 403) "Sign in again to connect this phone."
            else failure(r.body, r.code), r.code)
        }
        return code
    }

    /** Exchanges the code for this phone's own tokens, which read the summary. */
    suspend fun redeem(base: String, code: String) {
        val r = send(base, "/api/v1/invitation-code/redeem", "POST", JSONObject().put("code", code.trim().uppercase()))
        val j = r.json()
        if (r.code != 200 || j == null) {
            throw ApiException(if (r.code == 404) "That code is not valid or has expired." else failure(r.body, r.code), r.code)
        }
        store.userId = j.getString("user_id")
        store.accessToken = j.getString("access_token")
        store.refreshToken = j.getString("refresh_token")
    }

    suspend fun signOut(base: String) {
        try { send(base, "/api/v1/auth/logout/", "POST", JSONObject()) } catch (_: ApiException) {}
        store.clearAccount(); pulledAt.clear()
    }

    /**
     * Permanently deletes the signed-in patient's account and all its data on the server (Google Play
     * and App Store account-deletion rules). The phone forgets the account only if the server agreed.
     */
    suspend fun deleteAccount(base: String) {
        val r = send(base, "/api/patient-info/me/", "DELETE", JSONObject().put("confirm", "DELETE"))
        if (r.code !in 200..299) {
            throw ApiException(if (r.code == 401 || r.code == 403) "Sign in again, then delete your account."
            else failure(r.body, r.code), r.code)
        }
        store.clearAccount(); pulledAt.clear()
    }

    // Data

    /** The 30-day aggregates, refreshing the token once if it has expired. */
    suspend fun summary(base: String): Summary {
        val uid = store.userId
        if (uid == null || store.accessToken == null) throw ApiException("Not connected. Sign in again.")
        val path = "/api/v1/sdk/users/$uid/wearable-summary/"
        var r = send(base, path, bearer = store.accessToken)
        if (r.code == 401 && refresh(base)) r = send(base, path, bearer = store.accessToken)
        // A 5xx (Cloudflare's 520 in front of Promop is usually a blip) is tried once more.
        if (r.code in 500..599) { kotlinx.coroutines.delay(1500); r = send(base, path, bearer = store.accessToken) }
        when (r.code) {
            200 -> return Summary.parse(r.body) ?: throw ApiException("Promop sent a summary this app could not read.")
            401 -> throw ApiException("Not signed in to Promop. Sign out and sign in again.", 401)
            403 -> throw ApiException("Promop has switched this record off.", 403)
            in 500..599 -> throw ApiException("Promop is not answering right now (${r.code}). Tap Refresh to try again.", r.code)
            else -> throw ApiException("Promop answered ${r.code}.", r.code)
        }
    }

    /** The recorded activities of the last 90 days, newest first; empty when the server has none (404). */
    suspend fun workouts(base: String): List<Workout> {
        val uid = store.userId
        if (uid == null || store.accessToken == null) throw ApiException("Not connected. Sign in again.")
        val path = "/api/v1/sdk/users/$uid/workouts/"
        var r = send(base, path, bearer = store.accessToken)
        if (r.code == 401 && refresh(base)) r = send(base, path, bearer = store.accessToken)
        if (r.code in 500..599) { kotlinx.coroutines.delay(1500); r = send(base, path, bearer = store.accessToken) }
        when (r.code) {
            200 -> return Workout.parseList(r.body) ?: throw ApiException("Promop sent workouts this app could not read.")
            404 -> return emptyList()
            401 -> throw ApiException("Not signed in to Promop. Sign out and sign in again.", 401)
            403 -> throw ApiException("Promop has switched this record off.", 403)
            in 500..599 -> throw ApiException("Promop is not answering right now (${r.code}). Tap Refresh to try again.", r.code)
            else -> throw ApiException("Promop answered ${r.code}.", r.code)
        }
    }

    /**
     * The tips about the workouts, read with the phone's own token; [zone] is the reader's, so "today" is theirs.
     * Null when there is no answer to show: an older server without the route or a record with sync off (404),
     * 401/403, or any failure. The phone-token route alone: the web-session route arrived in the same server
     * release, and the tips are only asked for after the workouts were read with this same token, so there is
     * nothing for a fallback to rescue.
     */
    suspend fun workoutInsights(base: String, zone: String = TimeZone.getDefault().id): WorkoutInsightsAnswer? {
        val uid = store.userId
        if (uid == null || store.accessToken == null) return null
        val path = "/api/v1/sdk/users/$uid/workout-insights/" +
            if (zone.isEmpty()) "" else "?tz=" + java.net.URLEncoder.encode(zone, "UTF-8")
        return try {
            var r = send(base, path, bearer = store.accessToken)
            if (r.code == 401 && refresh(base)) r = send(base, path, bearer = store.accessToken)
            if (r.code in 500..599) { kotlinx.coroutines.delay(1500); r = send(base, path, bearer = store.accessToken) }
            if (r.code == 200) WorkoutInsightsAnswer.parse(r.body) else null
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e   // a cancelled ask stays cancelled, so nothing is shown for it
        } catch (_: Exception) { null }   // any failure at all: no tips, never an error or a crash
    }

    // The AI summaries and tips: the member's choice

    /** Whether the member lets Promop send figures to Anthropic for the summaries and tips. */
    suspend fun aiConsent(base: String): AiConsentRead = try {
        aiConsentCall(base, null)?.let { AiConsentRead.from(it.code, it.body) } ?: AiConsentRead.Failed
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (_: Exception) { AiConsentRead.Failed }

    /** Saves that choice and returns it as Promop now has it. */
    suspend fun setAiConsent(base: String, granted: Boolean): AiConsent {
        val r = aiConsentCall(base, JSONObject().put("granted", granted))
            ?: throw ApiException("Not connected. Sign in again.")
        return (AiConsentRead.from(r.code, r.body) as? AiConsentRead.Answered)?.consent
            ?: throw ApiException("Promop answered ${r.code}.", r.code)
    }

    /** A GET, or a POST when there is a [body], with the phone's token; null when there is no token. */
    private suspend fun aiConsentCall(base: String, body: JSONObject?): Reply? {
        val uid = store.userId
        if (uid == null || store.accessToken == null) return null
        val path = "/api/v1/sdk/users/$uid/ai-consent/"
        val method = if (body == null) "GET" else "POST"
        var r = send(base, path, method, body, bearer = store.accessToken)
        if (r.code == 401 && refresh(base)) r = send(base, path, method, body, bearer = store.accessToken)
        if (r.code in 500..599) { kotlinx.coroutines.delay(1500); r = send(base, path, method, body, bearer = store.accessToken) }
        return r
    }

    // Garmin, Oura, WHOOP

    suspend fun connection(base: String, s: Service): ConnectionStatus {
        val r = send(base, "/api/v1/${s.slug}/connection/")
        val j = r.json()
        if (r.code != 200 || j == null) throw ApiException(failure(r.body, r.code), r.code)
        return ConnectionStatus(j.optBoolean("configured", true), j.optBoolean("connected"),
            // Oura and WHOOP say when they were last read; Garmin, which pushes, says when it last pushed.
            listOf("last_sync_at", "last_push_at").firstNotNullOfOrNull { k ->
                if (j.isNull(k)) null else j.optString(k).ifEmpty { null }
            })
    }

    /** Promop's consent page for the signed-in patient; the consent is tied to this session's cookie. */
    suspend fun startConnect(base: String, s: Service): String {
        val r = send(base, "/api/v1/${s.slug}/oauth/start/", "POST", JSONObject())
        val url = r.json()?.optString("authorize_url").orEmpty()
        if (r.code != 200 || url.isEmpty()) throw ApiException(failure(r.body, r.code), r.code)
        return url
    }

    /** True when the service was told to stop sending. */
    suspend fun disconnect(base: String, s: Service): Boolean {
        val r = send(base, "/api/v1/${s.slug}/connection/", "DELETE", JSONObject())
        if (r.code != 200) throw ApiException(failure(r.body, r.code), r.code)
        return r.json()?.optBoolean("${s.slug}_notified", true) ?: true
    }

    /** Oura and WHOOP read their days, up to today, when asked. */
    suspend fun syncService(base: String, s: Service): Synced {
        val u = send(base, "/api/v1/user/")
        val user = u.json()?.optJSONObject("user")
        val key = listOf("own_patient_person_id", "person_id").firstOrNull { user != null && user.has(it) && !user.isNull(it) }
        if (u.code != 200 || user == null || key == null) throw ApiException(failure(u.body, u.code), u.code)
        val r = send(base, "/api/v1/${s.slug}/sync/", "POST", JSONObject().put("person_id", user.getInt(key)))
        if (r.code !in 200..299) throw ApiException(failure(r.body, r.code), r.code)
        val j = r.json()
        val created = j?.optInt("samples_created", 0) ?: 0
        return Synced(when {
            j?.optString("skipped") == "recent" -> "Already synced a moment ago."
            j?.has("samples_created") == true -> "Synced from ${s.label}: $created new value${if (created == 1) "" else "s"}."
            else -> "Synced from ${s.label}."
        }, created > 0 || (j?.optInt("replaced", 0) ?: 0) > 0)
    }

    /** Whether Promop can keep, and does keep, this account's Garmin Connect Personal API key. Never the key. */
    suspend fun garminKey(base: String, forget: Boolean = false): GarminKey {
        val r = send(base, "/api/v1/patient-records/garmin-key/", if (forget) "DELETE" else "GET")
        if (r.code != 200) throw ApiException(failure(r.body, r.code), r.code)
        val j = r.json()
        return GarminKey(canSave = j?.optBoolean("can_save") == true, saved = j?.optBoolean("saved") == true)
    }

    /**
     * Garmin pushes only new days by itself, so the past is read the way Promop's website does: with
     * the patient's own Garmin Connect Personal API key, for 1 to 90 days up to [today] (the phone's
     * date: left out, Promop stops at yesterday). With no [apiKey] the one Promop saved is used.
     * Promop reads Garmin while this waits, so it can take a minute or two.
     */
    suspend fun garminHistory(base: String, apiKey: String?, remember: Boolean, days: Int,
                              today: LocalDate = LocalDate.now(), readSeconds: Long = 300): Synced {
        val body = JSONObject().put("days", days).put("remember", remember).put("end_date", today.toString())
        if (!apiKey.isNullOrBlank()) body.put("api_key", apiKey.trim())
        val r = send(base, "/api/v1/patient-records/sync-garmin/", "POST", body, readSeconds = readSeconds)
        if (r.code != 200) throw ApiException(failure(r.body, r.code), r.code)
        val j = r.json()
        val created = j?.optInt("samples_created", 0) ?: 0
        val same = j?.optInt("duplicates_skipped", 0) ?: 0
        val from = j?.optString("start_date").orEmpty(); val to = j?.optString("end_date").orEmpty()
        val failed = j?.optJSONArray("datasets_failed")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val labels = mapOf("hrv" to "HRV", "sleep" to "sleep", "vo2_max" to "VO2 max")
        return Synced(buildString {
            append("Read ${if (from.isNotEmpty()) "$from to $to" else "$days days"} from Garmin Connect: ")
            append("$created new value${if (created == 1) "" else "s"}")
            if (same > 0) append(" ($same already there)")
            append(".")
            if (failed.isNotEmpty()) append(" Garmin did not return ${failed.joinToString(", ") { labels[it] ?: it }}.")
            if (j?.optBoolean("key_saved") == true) append(" Your key is saved for next time.")
        }, created > 0 || (j?.optInt("replaced", 0) ?: 0) > 0)
    }

    /** When Refresh last asked for each account, so tapping it again does not spend Promop's 20 reads an hour. */
    private val pulledAt = java.util.concurrent.ConcurrentHashMap<Service, Long>()

    /** Takes [s]'s turn, unless it had one in the last [REFRESH_EVERY_MS]. A read still under way counts,
     *  so two Refreshes never ask twice. The turn's time, or null. */
    private fun claim(s: Service): Long? {
        val t = now()
        var mine = false
        pulledAt.compute(s) { _, last -> if (last != null && t - last < REFRESH_EVERY_MS) last else { mine = true; t } }
        return if (mine) t else null
    }

    /**
     * Refresh: asks Promop to read each of the [connected] accounts now, since it only reads Oura every
     * few hours, WHOOP when asked, and Garmin when Garmin pushes. Oura and WHOOP are synced; Garmin's last
     * [REFRESH_GARMIN_DAYS] days are read if a key is saved (without one only Garmin's own push brings
     * its days). Each at most once in [REFRESH_EVERY_MS]. An account that answered was read as of now, new
     * values or not, so its "last sync" has moved: [Pulled.asked]. A lapsed web
     * session, a rate limit or a service being down is not an error here: the caller shows what Promop
     * has either way.
     */
    suspend fun pull(base: String, connected: Set<Service>, today: LocalDate = LocalDate.now()): Pulled = coroutineScope {
        connected.mapNotNull { s -> claim(s)?.let { s to it } }.map { (s, turn) ->
            async {
                var read: Synced? = null
                try {
                    read = when {
                        s.hasSync -> syncService(base, s)
                        garminKey(base).saved -> garminHistory(base, null, false, REFRESH_GARMIN_DAYS, today, REFRESH_GARMIN_SECONDS)
                        else -> null
                    }
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Not read: the summary is shown as it is.
                } finally {
                    if (read == null) pulledAt.remove(s, turn)   // a read that did not answer is tried again next time
                }
                read
            }
        }.awaitAll().let { reads -> Pulled(reads.any { it != null }, reads.any { it?.changed == true }) }
    }

    /** The session cookies the consent page needs, to be handed to the web view. */
    fun sessionCookies(base: String): List<String> {
        val url = base.toHttpUrlOrNull() ?: return emptyList()
        return http.cookieJar.loadForRequest(url).map { it.toString() }
    }

    /** Sends Health Connect readings to this phone's record; refreshes the token once if it has expired. */
    suspend fun sync(base: String, bodies: List<JSONObject>) {
        val uid = store.userId
        if (uid == null || store.accessToken == null) throw ApiException("Not connected. Sign in again.")
        val path = "/api/v1/sdk/users/$uid/sync"
        for (body in bodies) {
            var r = send(base, path, "POST", body, bearer = store.accessToken)
            if (r.code == 401 && refresh(base)) r = send(base, path, "POST", body, bearer = store.accessToken)
            if (r.code !in 200..299) throw ApiException(
                if (r.code == 401) "Not signed in to Promop. Sign out and sign in again." else failure(r.body, r.code), r.code)
        }
    }

    private suspend fun refresh(base: String): Boolean {
        val token = store.refreshToken ?: return false
        val r = send(base, "/api/v1/token/refresh", "POST", JSONObject().put("refresh_token", token))
        val access = r.json()?.optString("access_token").orEmpty()
        if (r.code != 200 || access.isEmpty()) return false
        store.accessToken = access
        return true
    }

    /** The note for each Wearables section, written by Claude on the server; empty when off. */
    suspend fun notes(base: String, personId: Int): Map<String, Note> {
        // The phone's own token first: it refreshes by itself, so the notes do not stop when the web
        // session lapses. A server that cannot answer that way is asked with the session, as before.
        val uid = store.userId
        if (uid != null && store.accessToken != null) {
            val path = "/api/v1/sdk/users/$uid/wearable-summaries/"
            var t = send(base, path, bearer = store.accessToken)
            if (t.code == 401 && refresh(base)) t = send(base, path, bearer = store.accessToken)
            if (t.code == 200) return parseNotes(t.json())
        }
        val r = send(base, "/api/v1/patient-records/$personId/wearable-summaries/")
        return if (r.code == 200) parseNotes(r.json()) else emptyMap()
    }

    private fun parseNotes(j: JSONObject?): Map<String, Note> {
        if (j == null || !j.optBoolean("available")) return emptyMap()
        val sections = j.optJSONObject("sections") ?: return emptyMap()
        return sections.keys().asSequence().associateWith { k ->
            val s = sections.getJSONObject(k)
            val recs = s.optJSONArray("recommendations")
            Note(s.optString("summary"), (0 until (recs?.length() ?: 0)).map { recs!!.getString(it) })
        }
    }

    companion object {
        const val DEFAULT_HOST = "https://promop.phrame.org"
        /** What Refresh reads from Garmin: today, and yesterday now that its day is whole. */
        const val REFRESH_GARMIN_DAYS = 2
        /** Two days take seconds; a Refresh does not wait the minutes a 90-day read is given. */
        const val REFRESH_GARMIN_SECONDS = 45L
        /** As long as Promop itself answers "read a moment ago" for Oura and WHOOP. */
        const val REFRESH_EVERY_MS = 5 * 60 * 1000L

        /** The address as a base URL, or null when it is not an http(s) address. */
        fun normalized(host: String): String? {
            var s = host.trim()
            if (s.isEmpty()) return null
            if (!s.contains("://")) s = "https://$s"
            s = s.trimEnd('/')
            val url = s.toHttpUrlOrNull() ?: return null
            return if (url.host.isNotEmpty()) s else null
        }

        /** The server's own words when it gave any, else the status. */
        fun failure(body: String, code: Int): String {
            try {
                val o = JSONObject(body)
                o.optJSONObject("errors")?.let { e ->
                    val lines = e.keys().asSequence().flatMap { k ->
                        val a = e.optJSONArray(k)
                        (0 until (a?.length() ?: 0)).map { a!!.getString(it) }.asSequence()
                    }.toList()
                    if (lines.isNotEmpty()) return lines.joinToString(" ")
                }
                o.optString("error").takeIf { it.isNotEmpty() }?.let { return it }
                o.optString("detail").takeIf { it.isNotEmpty() }?.let { return it }
            } catch (_: Exception) {}
            return if (code == 429) "Too many tries. Wait a few minutes and try again." else "Promop answered $code."
        }
    }
}
