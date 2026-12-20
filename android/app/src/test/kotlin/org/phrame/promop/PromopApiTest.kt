package org.phrame.promop

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class PromopApiTest {
    private lateinit var server: MockWebServer
    private lateinit var store: MemoryStore
    private lateinit var api: PromopApi
    private lateinit var base: String
    private val org = Organization("Demo", "demo")

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        base = server.url("/").toString().trimEnd('/')
        store = MemoryStore()
        api = PromopApi(store)
    }
    @After fun tearDown() = server.shutdown()

    private fun reply(code: Int, body: String) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    // server address

    @Test fun defaultServerIsProduction() = assertEquals("https://promop.phrame.org", PromopApi.DEFAULT_HOST)

    @Test fun normalizedAcceptsPickedServers() {
        assertEquals("https://promop.example.org", PromopApi.normalized("promop.example.org"))
        assertEquals("https://promop.example.org", PromopApi.normalized("  https://promop.example.org/ "))
        assertEquals("http://localhost:8000", PromopApi.normalized("http://localhost:8000"))
    }

    @Test fun normalizedRejectsJunk() {
        assertNull(PromopApi.normalized(""))
        assertNull(PromopApi.normalized("   "))
        assertNull(PromopApi.normalized("ftp://promop.example.org"))
        assertNull(PromopApi.normalized("https://"))
    }

    @Test fun nonPromopServerIsRejected() = runTest {
        reply(404, "{}")
        val e = runCatching { api.organizations(base) }.exceptionOrNull()
        assertTrue(e is ApiException && e.message!!.contains("Promop"))
    }

    @Test fun organizationsDecode() = runTest {
        reply(200, """[{"name":"Demo","slug":"demo"}]""")
        assertEquals(listOf(org), api.organizations(base))
    }

    // sign up

    @Test fun signUpPostsToOrgAndAsksForVerification() = runTest {
        reply(201, """{"person_id":7,"email_verification_required":true}""")
        val out = api.signUp(base, org, "a@b.org", "pw", "A", "B")
        assertEquals(SignUpOutcome.VERIFY_EMAIL, out)
        val req = server.takeRequest()
        assertEquals("/api/v1/orgs/demo/patient-signup/", req.path)
        val body = JSONObject(req.body.readUtf8())
        assertEquals("a@b.org", body.getString("email"))
        assertEquals("A", body.getString("given_name"))
        assertTrue(body.getBoolean("own_app"))
    }

    @Test fun signUpShowsFieldErrors() = runTest {
        reply(400, """{"errors":{"password":["Too short."]}}""")
        val e = runCatching { api.signUp(base, org, "a@b.org", "x", "", "") }.exceptionOrNull()
        assertEquals("Too short.", e?.message)
    }

    @Test fun signUpExistingEmailSaysLogIn() = runTest {
        reply(409, """{"error":"An account with this email already exists. Please log in instead."}""")
        val e = runCatching { api.signUp(base, org, "a@b.org", "pw", "", "") }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("log in"))
    }

    // sign in and the patient record

    @Test fun signInThenAsksForPatientRecord() = runTest {
        reply(200, """{"message":"ok"}""")
        reply(200, """{"user":{"person_id":42,"is_patient":true}}""")
        assertEquals(42, api.signIn(base, "a@b.org", "pw"))
        assertEquals("/api/v1/auth/login/", server.takeRequest().path)
        assertEquals("/api/v1/user/", server.takeRequest().path)
    }

    @Test fun wrongPasswordStopsBeforeRecord() = runTest {
        reply(401, """{"error":"Invalid credentials"}""")
        val e = runCatching { api.signIn(base, "a@b.org", "bad") }.exceptionOrNull()
        assertEquals("Email or password is not right.", e?.message)
        assertEquals(1, server.requestCount)
    }

    @Test fun unverifiedEmailShowsServerMessage() = runTest {
        reply(403, """{"error":"Please verify your email address before signing in.","code":"email_not_verified"}""")
        val e = runCatching { api.signIn(base, "a@b.org", "pw") }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("verify your email"))
    }

    @Test fun staffWithOwnPatientRecordIsAccepted() = runTest {
        reply(200, "{}")
        reply(200, """{"user":{"person_id":null,"own_patient_person_id":6}}""")
        assertEquals(6, api.signIn(base, "staff@b.org", "pw"))
    }

    @Test fun accountWithoutPatientRecordIsRefused() = runTest {
        reply(200, "{}")
        reply(200, """{"user":{"person_id":null}}""")
        val e = runCatching { api.signIn(base, "doc@b.org", "pw") }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("no patient record"))
    }

    @Test fun sessionCookieIsSentOnLaterCalls() = runTest {
        server.enqueue(MockResponse().setBody("{}").addHeader("Set-Cookie", "sessionid=abc; Path=/; Max-Age=3600"))
        reply(200, """{"user":{"person_id":1}}""")
        api.signIn(base, "a@b.org", "pw")
        server.takeRequest()
        assertTrue(server.takeRequest().getHeader("Cookie")!!.contains("sessionid=abc"))
    }

    // forgot password

    @Test fun passwordResetPostsTheEmail() = runTest {
        reply(200, """{"detail":"If an account exists with that email, a reset link has been sent."}""")
        api.requestPasswordReset(base, "a@b.org")
        val req = server.takeRequest()
        assertEquals("/api/v1/auth/request-reset/", req.path)
        assertEquals("a@b.org", JSONObject(req.body.readUtf8()).getString("email"))
    }

    @Test fun passwordResetTooManyTries() = runTest {
        reply(429, "{}")
        val e = runCatching { api.requestPasswordReset(base, "a@b.org") }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("Too many"))
    }

    // delete account

    @Test fun deleteAccountSendsConfirmAndForgetsThePhone() = runTest {
        store.email = "a@b.org"; store.userId = "u1"; store.onboarded = true
        reply(200, "{}")
        api.deleteAccount(base)
        val req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/api/patient-info/me/", req.path)
        assertEquals("DELETE", JSONObject(req.body.readUtf8()).getString("confirm"))
        assertEquals(null, store.email); assertEquals(null, store.userId); assertEquals(false, store.onboarded)
    }

    @Test fun deleteAccountRefusedKeepsTheAccountOnThePhone() = runTest {
        store.email = "a@b.org"
        reply(403, "{}")
        val e = runCatching { api.deleteAccount(base) }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("Sign in again"))
        assertEquals("a@b.org", store.email)
    }

    // connecting this phone

    @Test fun makeCodeSendsTimeZone() = runTest {
        reply(201, """{"code":"ABCD1234"}""")
        assertEquals("ABCD1234", api.makeCode(base))
        val req = server.takeRequest()
        assertEquals("/api/v1/open-wearables/invitation-code/", req.path)
        assertTrue(JSONObject(req.body.readUtf8()).has("time_zone"))
    }

    @Test fun makeCodeWhenSignedOut() = runTest {
        reply(403, "{}")
        val e = runCatching { api.makeCode(base) }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("Sign in again"))
    }

    @Test fun redeemKeepsTokens() = runTest {
        reply(200, """{"access_token":"a","refresh_token":"r","user_id":"u-1"}""")
        api.redeem(base, " abcd1234 ")
        assertEquals("ABCD1234", JSONObject(server.takeRequest().body.readUtf8()).getString("code"))
        assertEquals(Triple("a", "r", "u-1"), Triple(store.accessToken, store.refreshToken, store.userId))
    }

    // reading data

    private val summaryJson = """{"last_sync_at":"2026-01-01T10:00:00Z","coverage_ratio":0.8,"metrics":[
        {"field":"median_daily_steps_30d","value":8123.0,"days":[{"date":"2026-01-01","value":8000,"in_window":true}]},
        {"field":"activity_trend_30d","value":"insufficient_data","days":[]},
        {"field":"body_mass_avg_30d","value":null,"days":[]}]}"""

    @Test fun summaryRefreshesAnExpiredToken() = runTest {
        store.userId = "u-1"; store.accessToken = "old"; store.refreshToken = "r"
        reply(401, "{}")
        reply(200, """{"access_token":"new"}""")
        reply(200, summaryJson)
        val s = api.summary(base)
        assertEquals(8123.0, s.metrics["median_daily_steps_30d"]!!.number!!, 0.0)
        assertEquals("new", store.accessToken)
        assertEquals("Bearer old", server.takeRequest().getHeader("Authorization"))
        assertEquals("/api/v1/token/refresh", server.takeRequest().path)
        assertEquals("Bearer new", server.takeRequest().getHeader("Authorization"))
    }

    @Test fun summaryWithoutTokensAsksToSignIn() = runTest {
        val e = runCatching { api.summary(base) }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("Sign in"))
    }

    @Test fun summaryRecordSwitchedOff() = runTest {
        store.userId = "u-1"; store.accessToken = "a"
        reply(403, "{}")
        val e = runCatching { api.summary(base) }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("switched this record off"))
    }

    @Test fun summaryValuesDisplay() {
        val s = Summary.parse(summaryJson)!!
        assertEquals("8123", s.metrics["median_daily_steps_30d"].display(0))
        assertEquals("Not enough data", s.metrics["activity_trend_30d"].display(0))
        assertNull(s.metrics["body_mass_avg_30d"].display(1))
        assertNull(s.metrics["missing"].display(1))
    }

    @Test fun notesDecodeAndAreEmptyWhenOff() = runTest {
        reply(200, """{"available":true,"sections":{"sleep":{"summary":"Good.","recommendations":["Go to bed earlier"]}}}""")
        val notes = api.notes(base, 42)
        assertEquals(listOf("Go to bed earlier"), notes["sleep"]!!.recommendations)
        assertEquals("/api/v1/patient-records/42/wearable-summaries/", server.takeRequest().path)
        reply(200, """{"available":false,"sections":{}}""")
        assertTrue(api.notes(base, 42).isEmpty())
    }

    @Test fun notesAreReadWithThePhonesOwnTokenWhenTheServerCanAnswerThatWay() = runTest {
        store.userId = "u-1"; store.accessToken = "tok"
        reply(200, """{"available":true,"sections":{"sleep":{"summary":"Good.","recommendations":["Sleep in"]}}}""")
        assertEquals(listOf("Sleep in"), api.notes(base, 42)["sleep"]!!.recommendations)
        val req = server.takeRequest()
        assertEquals("/api/v1/sdk/users/u-1/wearable-summaries/", req.path)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertEquals(1, server.requestCount)
    }

    @Test fun notesFallBackToTheWebSessionOnAServerWithoutTheTokenRoute() = runTest {
        store.userId = "u-1"; store.accessToken = "tok"
        reply(404, "")
        reply(200, """{"available":true,"sections":{"sleep":{"summary":"Good.","recommendations":["Sleep in"]}}}""")
        assertEquals(listOf("Sleep in"), api.notes(base, 42)["sleep"]!!.recommendations)
        assertEquals("/api/v1/sdk/users/u-1/wearable-summaries/", server.takeRequest().path)
        assertEquals("/api/v1/patient-records/42/wearable-summaries/", server.takeRequest().path)
    }

    @Test fun everyNoteSectionHasTiles() {
        val keys = SECTIONS.mapNotNull { it.key }.toSet()
        assertTrue(keys.containsAll(listOf("activity", "sleep", "body", "cardiovascular")))
    }

    // a blip in front of Promop

    @Test fun aServerErrorIsTriedOnceMoreAndThenSucceeds() = runTest {
        store.userId = "u-1"; store.accessToken = "a"; store.refreshToken = "r"
        reply(520, "")
        reply(200, """{"metrics":[]}""")
        assertNotNull(api.summary(base))
        assertEquals(2, server.requestCount)
    }

    @Test fun aServerErrorThatLastsSaysSoAndHowToRetry() = runTest {
        store.userId = "u-1"; store.accessToken = "a"; store.refreshToken = "r"
        reply(520, ""); reply(520, "")
        val e = runCatching { api.summary(base) }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("520") && e.message!!.contains("Refresh"))
        assertEquals(2, server.requestCount)
    }

    // workouts

    private val workoutsJson = """{"workouts":[
        {"id":"a1","source":"garmin","source_label":"Garmin","activity_type":"running","activity_label":"Running","title":"Morning run",
         "start":"2026-12-18T07:00:00Z","end":"2026-12-18T07:45:00Z","duration_minutes":45.0,"distance_km":8.2,"active_energy_kcal":520.0,
         "avg_heart_rate":142.0,"max_heart_rate":171.0},
        {"id":"b2","source":"oura","source_label":"Oura","activity_type":"yoga","activity_label":"Yoga","title":null,
         "start":"2026-12-17T18:00:00Z","end":"2026-12-17T18:30:00Z","duration_minutes":30.0,"distance_km":null,"active_energy_kcal":null,
         "avg_heart_rate":null,"max_heart_rate":null}]}"""

    @Test fun workoutsAreReadWithTheirOptionalFigures() = runTest {
        store.userId = "u-1"; store.accessToken = "tok"
        reply(200, workoutsJson)
        val list = api.workouts(base)
        assertEquals("/api/v1/sdk/users/u-1/workouts/", server.takeRequest().path)
        assertEquals(2, list.size)
        assertEquals("Morning run", list[0].title)
        assertEquals(8.2, list[0].distanceKm!!, 0.0)
        assertNull(list[1].title); assertNull(list[1].distanceKm); assertNull(list[1].avgHeartRate)
        assertEquals("Garmin · 45 min · 8.20 km · 520 kcal · avg 142 bpm · max 171 bpm", workoutDetail(list[0]))
        assertEquals("Oura · 30 min", workoutDetail(list[1]))
    }

    @Test fun noWorkoutsRouteMeansNoWorkouts() = runTest {
        store.userId = "u-1"; store.accessToken = "tok"
        reply(404, "{}")
        assertTrue(api.workouts(base).isEmpty())
    }

    @Test fun tabTitlesAreShortAndWorkoutsFollowsActivity() {
        assertEquals(listOf("Activity", "Workouts", "Sleep", "Body", "Heart", "Gait"), SECTIONS.map { it.title })
    }

    @Test fun aWorkoutIsRoundedNotCutOffAndNamedLikeOnIos() {
        val w = Workout("x", "garmin", "Garmin", "Running", "Morning run", java.time.Instant.parse("2026-12-18T07:00:00Z"),
            java.time.Instant.parse("2026-12-18T07:46:00Z"), 45.9, null, 519.6, 141.9, 171.4)
        assertEquals("Garmin · 46 min · 520 kcal · avg 142 bpm · max 171 bpm", workoutDetail(w))
        assertEquals("Morning run · Running", workoutHeading(w))
        assertEquals("Running", workoutHeading(w.copy(title = null)))
    }

    @Test fun aWorkoutFromSeveralDevicesNamesThemAll() {
        val body = """{"workouts":[{"id":"Garmin:1","source":"Garmin","source_label":"Garmin","start":"2026-12-17T18:00:00Z","end":"2026-12-17T18:45:00Z","duration_minutes":45.0,"sources":[{"source":"Garmin","source_label":"Garmin"},{"source":"Apple","source_label":"Apple Health"}]},{"id":"o","source":"oura","start":"2026-12-17T08:00:00Z","end":"2026-12-17T08:30:00Z","duration_minutes":30.0}]}"""
        val (merged, single) = Workout.parseList(body)!!
        assertEquals("Garmin + Apple Health", merged.deviceLabels)
        assertEquals(listOf("Garmin", "Apple"), merged.devices.map { it.first })
        assertTrue(workoutDetail(merged).startsWith("Garmin + Apple Health · 45 min"))
        // An older server sends no list: the one device.
        assertEquals(listOf("oura" to "oura"), single.devices)
    }

    @Test fun aBadSourcesEntryNeverDropsTheWorkout() {
        val body = """{"workouts":[{"id":"a","source":"Garmin","source_label":"Garmin","start":"2026-12-17T18:00:00Z","end":"2026-12-17T18:45:00Z","duration_minutes":45.0,"sources":[5,{"source":null},{"source":"Garmin"},{"source":"Garmin","source_label":"Garmin"},{"source":"Apple","source_label":null}]},{"id":"b","source":"oura","start":"2026-12-17T08:00:00Z","end":"2026-12-17T08:30:00Z","duration_minutes":30.0,"sources":"nope"}]}"""
        val (a, b) = Workout.parseList(body)!!
        assertEquals(listOf("Garmin" to "Garmin", "Apple" to "Apple"), a.devices)
        assertEquals("Garmin + Apple", a.deviceLabels)
        assertEquals(listOf("oura" to "oura"), b.devices)
    }

    @Test fun oneBadWorkoutItemDoesNotDropTheRest() {
        val body = """{"workouts":[{"id":"bad"},{"id":"ok","source":"oura","start":"2026-12-17T18:00:00Z","end":"2026-12-17T18:30:00Z","duration_minutes":30.0}]}"""
        assertEquals(listOf("ok"), Workout.parseList(body)!!.map { it.id })
    }

    @Test fun theOptionalPermissionsAreAskedOnceAndRememberedPerPhone() {
        assertFalse(store.askedOptionalPermissions)
        store.askedOptionalPermissions = true
        store.clearAccount()
        assertTrue(store.askedOptionalPermissions)
    }

    @Test fun thePermissionSheetShowsForMissingCoreOrForUnaskedOptional() {
        assertTrue(needsPermissionSheet(coreGranted = false, optionalMissing = false, askedOptional = true))
        assertTrue(needsPermissionSheet(coreGranted = true, optionalMissing = true, askedOptional = false))
        assertFalse(needsPermissionSheet(coreGranted = true, optionalMissing = true, askedOptional = true))
        assertFalse(needsPermissionSheet(coreGranted = true, optionalMissing = false, askedOptional = false))
    }
}
