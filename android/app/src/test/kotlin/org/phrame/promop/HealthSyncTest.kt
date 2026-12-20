package org.phrame.promop

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class HealthSyncTest {
    private lateinit var server: MockWebServer
    private lateinit var store: MemoryStore
    private lateinit var api: PromopApi
    private val base get() = server.url("").toString().trimEnd('/')

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        store = MemoryStore().apply { userId = "u-1"; accessToken = "tok"; refreshToken = "ref" }
        api = PromopApi(store)
    }
    @After fun tearDown() = server.shutdown()

    private val t0 = Instant.parse("2026-12-10T08:00:00Z")

    @Test fun bodyNamesTheAppThatWroteEachReadingAndOmitsItWhenUnknown() {
        val b = HealthPayload.bodies(
            listOf(HcRecord("STEP_COUNT", "s1", t0, t0.plusSeconds(60), 5.0, "count", null, "com.ouraring.oura"),
                HcRecord("STEP_COUNT", "s2", t0, t0.plusSeconds(60), 5.0, "count")),
            listOf(HcSleep("z1", "deep", t0, t0.plusSeconds(3600), null, "com.garmin.android.apps.connectmobile")),
            listOf(HcWorkout("w1", t0, t0.plusSeconds(1800), null, "com.ouraring.oura")),
        )
        val recs = b[0].getJSONObject("data").getJSONArray("records")
        assertEquals("com.ouraring.oura", recs.getJSONObject(0).getJSONObject("source").getString("appId"))
        assertFalse(recs.getJSONObject(1).has("source"))
        assertEquals("com.garmin.android.apps.connectmobile",
            b[1].getJSONObject("data").getJSONArray("sleep").getJSONObject(0).getJSONObject("source").getString("appId"))
        assertEquals("com.ouraring.oura",
            b[2].getJSONObject("data").getJSONArray("workouts").getJSONObject(0).getJSONObject("source").getString("appId"))
    }

    @Test fun workoutCarriesItsTypeTitleAndFiguresOnlyWhenKnown() {
        val b = HealthPayload.bodies(emptyList(), emptyList(), listOf(
            HcWorkout("w1", t0, t0.plusSeconds(1800), null, "com.garmin", "running", "Morning run", 5200.0, 410.0, 140.0, 165.0),
            HcWorkout("w2", t0, t0.plusSeconds(1800))))
        val w = b[0].getJSONObject("data").getJSONArray("workouts")
        val a = w.getJSONObject(0)
        assertEquals("running", a.getString("type")); assertEquals("Morning run", a.getString("title"))
        assertEquals(5200.0, a.getDouble("distanceMeters"), 0.0); assertEquals(410.0, a.getDouble("activeEnergyKcal"), 0.0)
        assertEquals(140.0, a.getDouble("averageHeartRate"), 0.0); assertEquals(165.0, a.getDouble("maxHeartRate"), 0.0)
        val bare = w.getJSONObject(1)
        listOf("type", "title", "distanceMeters", "activeEnergyKcal", "averageHeartRate", "maxHeartRate").forEach { assertFalse(it, bare.has(it)) }
    }

    @Test fun bodyUsesTheNamesAndUnitsPromopReads() {
        val b = HealthPayload.bodies(
            listOf(HcRecord("STEP_COUNT", "s1", t0, t0.plusSeconds(60), 120.0, "count", ZoneOffset.ofHours(-8))),
            listOf(HcSleep("z1", "deep", t0, t0.plusSeconds(3600))),
            listOf(HcWorkout("w1", t0, t0.plusSeconds(1800))),
        )
        assertEquals(3, b.size)
        assertTrue(b.all { it.getString("provider") == "health_connect" })
        val rec = b[0].getJSONObject("data").getJSONArray("records").getJSONObject(0)
        assertEquals("STEP_COUNT", rec.getString("type"))
        assertEquals("s1", rec.getString("id"))
        assertEquals(120.0, rec.getDouble("value"), 0.0)
        assertEquals("2026-12-10T08:00:00Z", rec.getString("startDate"))
        assertEquals("-08:00", rec.getString("zoneOffset"))
        assertEquals("deep", b[1].getJSONObject("data").getJSONArray("sleep").getJSONObject(0).getString("stage"))
        assertEquals("w1", b[2].getJSONObject("data").getJSONArray("workouts").getJSONObject(0).getString("id"))
    }

    @Test fun largeListsAreSplitIntoBatches() {
        val many = (1..HealthPayload.BATCH + 1).map { HcRecord("STEP_COUNT", "s$it", t0, t0, 1.0, "count") }
        assertEquals(2, HealthPayload.bodies(many, emptyList(), emptyList()).size)
        assertEquals(0, HealthPayload.bodies(emptyList(), emptyList(), emptyList()).size)
    }

    @Test fun stagesMapToPromopNames() {
        assertEquals(listOf("sleeping", "light", "deep", "rem", "awake", "awake", "out_of_bed", "unknown"),
            listOf(2, 4, 5, 6, 1, 7, 3, 0).map { HealthPayload.stageName(it) })
    }

    @Test fun syncPostsWithTheBearerToken() = runTest {
        server.enqueue(MockResponse().setResponseCode(202).setBody("""{"status_code":202}"""))
        api.sync(base, HealthPayload.bodies(listOf(HcRecord("STEP_COUNT", "s1", t0, null, 5.0, "count")), emptyList(), emptyList()))
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/api/v1/sdk/users/u-1/sync", r.path)
        assertEquals("Bearer tok", r.getHeader("Authorization"))
    }

    @Test fun expiredTokenIsRefreshedOnceAndRetried() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        server.enqueue(MockResponse().setBody("""{"access_token":"new"}"""))
        server.enqueue(MockResponse().setResponseCode(202).setBody("{}"))
        api.sync(base, HealthPayload.bodies(listOf(HcRecord("STEP_COUNT", "s1", t0, null, 5.0, "count")), emptyList(), emptyList()))
        assertEquals("new", store.accessToken)
        server.takeRequest(); server.takeRequest()
        assertEquals("Bearer new", server.takeRequest().getHeader("Authorization"))
    }

    @Test fun serverRefusalIsReported() = runTest {
        server.enqueue(MockResponse().setResponseCode(413).setBody("""{"detail":"Request body too large."}"""))
        val e = runCatching {
            api.sync(base, HealthPayload.bodies(listOf(HcRecord("STEP_COUNT", "s1", t0, null, 5.0, "count")), emptyList(), emptyList()))
        }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("too large"))
    }

    @Test fun notConnectedIsRefusedBeforeAnyRequest() = runTest {
        store.userId = null
        val e = runCatching { api.sync(base, listOf(org.json.JSONObject())) }.exceptionOrNull()
        assertTrue(e is ApiException)
        assertEquals(0, server.requestCount)
    }

    @Test fun everyExerciseTypeHasANameAndUnknownOnesKeepHealthConnectsOwn() {
        assertEquals("running", exerciseTypeName(androidx.health.connect.client.records.ExerciseSessionRecord.EXERCISE_TYPE_RUNNING))
        assertEquals("other", exerciseTypeName(androidx.health.connect.client.records.ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT))
        assertEquals("badminton", exerciseTypeName(androidx.health.connect.client.records.ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON))
        assertEquals("other", exerciseTypeName(-1))
    }
}
