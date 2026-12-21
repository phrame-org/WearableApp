package org.phrame.promop

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class ConnectedTest {
    private lateinit var server: MockWebServer
    private lateinit var api: PromopApi
    private val base get() = server.url("").toString().trimEnd('/')
    private fun reply(code: Int, body: String) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Before fun setUp() { server = MockWebServer().apply { start() }; api = PromopApi(MemoryStore()) }
    @After fun tearDown() = server.shutdown()

    @Test fun outcomeIsReadFromThePageThatPromopReturnsTo() {
        val b = "https://promop.test"
        fun p(u: String, s: Service = Service.GARMIN) = ConnectOutcome.parse(u, b, s)
        assertEquals(ConnectOutcome.CONNECTED, p("https://promop.test/?garmin=connected"))
        assertEquals(ConnectOutcome.DENIED, p("https://promop.test/?garmin=denied"))
        assertEquals(ConnectOutcome.IN_USE, p("https://promop.test/?garmin=in_use"))
        assertEquals(ConnectOutcome.ERROR, p("https://promop.test/?garmin=whatever"))
        assertEquals(ConnectOutcome.CONNECTED, p("https://promop.test?oura=connected", Service.OURA))
        assertNull("another service's outcome is not this one's", p("https://promop.test/?oura=connected"))
        assertNull("only Promop's own page counts", p("https://other.test/?garmin=connected"))
        assertNull(p("https://promop.test/api/v1/garmin/oauth/callback/?garmin=connected"))
        assertNull(p("https://connect.garmin.com/oauth2Confirm"))
    }

    @Test fun connectionStatusIsRead() = runTest {
        reply(200, """{"configured":true,"connected":true,"last_sync_at":"2026-12-12T10:00:00Z"}""")
        assertEquals(ConnectionStatus(true, true, "2026-12-12T10:00:00Z"), api.connection(base, Service.OURA))
        assertEquals("/api/v1/oura/connection/", server.takeRequest().path)
    }

    @Test fun nullLastSyncIsNone() = runTest {
        reply(200, """{"configured":true,"connected":true,"last_sync_at":null}""")
        assertNull(api.connection(base, Service.WHOOP).lastSyncAt)
    }

    @Test fun startConnectReturnsTheConsentPage() = runTest {
        reply(200, """{"authorize_url":"https://cloud.ouraring.com/oauth/authorize?x=1"}""")
        assertEquals("https://cloud.ouraring.com/oauth/authorize?x=1", api.startConnect(base, Service.OURA))
        val r = server.takeRequest()
        assertEquals("POST", r.method); assertEquals("/api/v1/oura/oauth/start/", r.path)
    }

    @Test fun startConnectShowsTheServersRefusal() = runTest {
        reply(403, """{"error":"Connect your Oura account from this site, signed in here."}""")
        val e = runCatching { api.startConnect(base, Service.OURA) }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("signed in here"))
    }

    @Test fun disconnectReportsWhetherTheServiceWasTold() = runTest {
        reply(200, """{"disconnected":true,"garmin_notified":false}""")
        assertFalse(api.disconnect(base, Service.GARMIN))
        assertEquals("DELETE", server.takeRequest().method)
    }

    @Test fun syncNamesTheOwnRecordAndReportsNewValues() = runTest {
        reply(200, """{"user":{"person_id":null,"own_patient_person_id":6}}""")
        reply(200, """{"samples_created":12}""")
        assertEquals(Synced("Synced from WHOOP: 12 new values.", changed = true), api.syncService(base, Service.WHOOP))
        server.takeRequest()
        val r = server.takeRequest()
        assertEquals("/api/v1/whoop/sync/", r.path)
        assertTrue(r.body.readUtf8().contains("\"person_id\":6"))
    }

    @Test fun garminHistoryIsReadWithThePatientsKeyForTheChosenDays() = runTest {
        reply(200, """{"samples_created":42,"duplicates_skipped":3,"replaced":0,"start_date":"2026-09-15","end_date":"2026-12-13","datasets_failed":["hrv"],"key_saved":true}""")
        val read = api.garminHistory(base, "  my-key-123  ", remember = true, days = 90, today = LocalDate.of(2026, 12, 13))
        val text = read.message
        assertTrue(read.changed)
        assertTrue(text.contains("42 new values") && text.contains("3 already there") && text.contains("2026-09-15 to 2026-12-13"))
        assertTrue(text.contains("did not return HRV") && text.contains("saved for next time"))
        val r = server.takeRequest()
        assertEquals("POST", r.method); assertEquals("/api/v1/patient-records/sync-garmin/", r.path)
        val body = JSONObject(r.body.readUtf8())
        assertEquals("my-key-123", body.getString("api_key"))
        assertEquals(90, body.getInt("days")); assertTrue(body.getBoolean("remember"))
        // The phone's own date, as the website sends: left out, Promop stops at yesterday (#51).
        assertEquals("2026-12-13", body.getString("end_date"))
    }

    @Test fun aSyncThatStoredNothingIsNotAChange() = runTest {
        reply(200, """{"user":{"person_id":6}}""")
        reply(200, """{"skipped":"recent","samples_created":0,"replaced":0,"last_sync_at":"2026-12-21T14:00:00+00:00"}""")
        assertEquals(Synced("Already synced a moment ago.", changed = false), api.syncService(base, Service.OURA))
        reply(200, """{"user":{"person_id":6}}""")
        reply(200, """{"samples_created":0,"replaced":4}""")
        assertTrue(api.syncService(base, Service.OURA).changed)   // a day's total replaced is new data too
    }

    // Refresh (#50)

    /** Answers by path, since Refresh asks the accounts at the same time; keeps what was asked. */
    private fun route(answers: Map<String, MockResponse>): MutableList<Pair<String, String>> {
        val asked = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                asked += request.path!! to request.body.readUtf8()
                return answers[request.path] ?: MockResponse().setResponseCode(404)
            }
        }
        return asked
    }
    private fun ok(body: String) = MockResponse().setResponseCode(200).setBody(body)

    @Test fun refreshSyncsTheConnectedAccountsAndReadsGarminThroughToday() = runTest {
        val asked = route(mapOf(
            "/api/v1/user/" to ok("""{"user":{"person_id":6}}"""),
            "/api/v1/whoop/sync/" to ok("""{"samples_created":3,"replaced":0}"""),
            "/api/v1/patient-records/garmin-key/" to ok("""{"can_save":true,"saved":true}"""),
            "/api/v1/patient-records/sync-garmin/" to ok("""{"samples_created":0,"duplicates_skipped":9,"replaced":0}"""),
        ))
        assertTrue(api.pull(base, setOf(Service.WHOOP, Service.GARMIN), today = LocalDate.of(2026, 12, 21)).changed)
        assertFalse(asked.any { it.first == "/api/v1/oura/sync/" })   // not connected: not asked
        assertTrue(asked.any { it.first == "/api/v1/whoop/sync/" })
        val garmin = JSONObject(asked.single { it.first == "/api/v1/patient-records/sync-garmin/" }.second)
        assertEquals(2, garmin.getInt("days")); assertEquals("2026-12-21", garmin.getString("end_date"))
        assertFalse(garmin.has("api_key")); assertFalse(garmin.getBoolean("remember"))
    }

    @Test fun refreshLeavesGarminAloneWithoutASavedKey() = runTest {
        val asked = route(mapOf("/api/v1/patient-records/garmin-key/" to ok("""{"can_save":true,"saved":false}""")))
        assertFalse(api.pull(base, setOf(Service.GARMIN)).changed)
        assertEquals(listOf("/api/v1/patient-records/garmin-key/"), asked.map { it.first })
    }

    @Test fun refreshAsksNothingOfAnAccountThatIsNotConnected() = runTest {
        // A disconnected Garmin is not read through a key that is still saved.
        val asked = route(mapOf("/api/v1/patient-records/garmin-key/" to ok("""{"can_save":true,"saved":true}""")))
        assertFalse(api.pull(base, emptySet()).changed)
        assertTrue(asked.isEmpty())
    }

    @Test fun twoRefreshesAtOnceAskAnAccountOnce() = runTest {
        val asked = route(mapOf(
            "/api/v1/user/" to ok("""{"user":{"person_id":6}}"""),
            "/api/v1/whoop/sync/" to ok("""{"samples_created":1}""").setBodyDelay(300, java.util.concurrent.TimeUnit.MILLISECONDS),
        ))
        val both = kotlinx.coroutines.coroutineScope {
            listOf(async { api.pull(base, setOf(Service.WHOOP)).changed }, async { api.pull(base, setOf(Service.WHOOP)).changed }).awaitAll()
        }
        assertEquals(listOf(false, true), both.sorted())   // the one that asked reports the new value
        assertEquals(1, asked.count { it.first == "/api/v1/whoop/sync/" })
    }

    @Test fun anAnswerThisAppCannotReadDoesNotBreakRefresh() = runTest {
        route(mapOf(
            "/api/v1/user/" to ok("""{"user":{"person_id":"six"}}"""),
            "/api/v1/patient-records/garmin-key/" to ok("""{"saved":true}"""),
            "/api/v1/patient-records/sync-garmin/" to ok("""{"samples_created":2}"""),
        ))
        assertTrue(api.pull(base, setOf(Service.OURA, Service.GARMIN)).changed)   // Garmin's values still count
    }

    @Test fun refreshIsNotBrokenByARefusedOrFailingSync() = runTest {
        route(mapOf(
            "/api/v1/user/" to ok("""{"user":{"person_id":6}}"""),
            "/api/v1/oura/sync/" to MockResponse().setResponseCode(429).setBody("""{"detail":"Request was throttled."}"""),
            "/api/v1/whoop/sync/" to ok("""{"samples_created":1}"""),
            "/api/v1/patient-records/garmin-key/" to MockResponse().setResponseCode(403).setBody("{}"),
        ))
        assertTrue(api.pull(base, setOf(Service.OURA, Service.WHOOP)).changed)   // WHOOP's new value still counts
    }

    @Test fun refreshReadsAnAccountAtMostOnceInFiveMinutes() = runTest {
        var clock = 1_000_000L
        api = PromopApi(MemoryStore(), now = { clock })
        val asked = route(mapOf(
            "/api/v1/user/" to ok("""{"user":{"person_id":6}}"""),
            "/api/v1/whoop/sync/" to ok("""{"samples_created":1}"""),
            "/api/v1/patient-records/garmin-key/" to ok("""{"can_save":true,"saved":true}"""),
            "/api/v1/patient-records/sync-garmin/" to ok("""{"samples_created":2}"""),
        ))
        fun reads() = asked.count { it.first == "/api/v1/patient-records/sync-garmin/" || it.first == "/api/v1/whoop/sync/" }
        val both = setOf(Service.WHOOP, Service.GARMIN)
        assertTrue(api.pull(base, both).changed); assertEquals(2, reads())
        clock += 60_000
        assertFalse(api.pull(base, both).changed); assertEquals(2, reads())
        clock += PromopApi.REFRESH_EVERY_MS
        assertTrue(api.pull(base, both).changed); assertEquals(4, reads())
    }

    @Test fun aReadThatDidNotAnswerIsTriedAgainOnTheNextRefresh() = runTest {
        val answers = mutableMapOf(
            "/api/v1/user/" to ok("""{"user":{"person_id":6}}"""),
            "/api/v1/oura/sync/" to MockResponse().setResponseCode(502).setBody("{}"),
            "/api/v1/patient-records/garmin-key/" to ok("""{"saved":false}"""),
        )
        val asked = route(answers)
        assertFalse(api.pull(base, setOf(Service.OURA)).changed)
        answers["/api/v1/oura/sync/"] = ok("""{"samples_created":5}""")
        assertTrue(api.pull(base, setOf(Service.OURA)).changed)
        assertEquals(2, asked.count { it.first == "/api/v1/oura/sync/" })
    }

    // Last sync (#52)

    @Test fun theLastSyncIsTheNewestTimeOfAConnectedAccount() {
        val whoop = ConnectionStatus(connected = true, lastSyncAt = "2026-12-21T14:03:22.123456+00:00")
        val oura = ConnectionStatus(connected = true, lastSyncAt = "2026-12-21T09:00:00+00:00")
        val gone = ConnectionStatus(connected = false, lastSyncAt = "2026-12-21T23:00:00+00:00")
        val never = ConnectionStatus(connected = true, lastSyncAt = null)
        assertEquals(Instant.parse("2026-12-21T14:03:22.123456Z"), latestSync(listOf(oura, whoop, gone, never)))
        assertNull(latestSync(listOf(gone, never)))
        assertNull(syncInstant("yesterday")); assertNull(syncInstant(null))
    }

    @Test fun aRefreshThatFoundNothingNewStillReadTheAccount() = runTest {
        // Promop read the account as of now, so its "last sync" moved: the screen reads the times again (#54).
        route(mutableMapOf(
            "/api/v1/user/" to ok("""{"user":{"person_id":6}}"""),
            "/api/v1/oura/sync/" to ok("""{"samples_created":0,"replaced":0,"last_sync_at":"2026-12-21T16:00:00+00:00"}"""),
            "/api/v1/whoop/sync/" to MockResponse().setResponseCode(503).setBody("""{"error":"down"}"""),
        ))
        assertEquals(Pulled(asked = true, changed = false), api.pull(base, setOf(Service.OURA)))
        // Asked within the last five minutes: nothing was asked, so there is nothing to read again.
        assertEquals(Pulled(asked = false, changed = false), api.pull(base, setOf(Service.OURA)))
        // Nor when the account did not answer.
        assertEquals(Pulled(asked = false, changed = false), api.pull(base, setOf(Service.WHOOP)))
    }

    @Test fun garminsTimeIsItsLastPush() = runTest {
        // Garmin pushes, so its connection says last_push_at where Oura and WHOOP say last_sync_at (#54).
        reply(200, """{"configured":true,"connected":true,"connected_at":"2026-12-01T08:00:00+00:00","last_push_at":"2026-12-21T15:10:00+00:00"}""")
        assertEquals("2026-12-21T15:10:00+00:00", api.connection(base, Service.GARMIN).lastSyncAt)
        reply(200, """{"configured":true,"connected":true,"last_push_at":null}""")
        assertNull(api.connection(base, Service.GARMIN).lastSyncAt)
    }

    @Test fun lastSyncIsTheNewerOfTheSummarysArrivalAndTheAccountsOwnTimes() {
        val body = """{"last_sync_at":"2026-12-21T00:00:00+00:00","last_received_at":"2026-12-21T16:20:00.5+00:00","coverage_ratio":null,"metrics":[]}"""
        val summary = Summary.parse(body)!!
        assertEquals("2026-12-21T16:20:00.5+00:00", summary.lastReceivedAt)
        val earlier = ConnectionStatus(connected = true, lastSyncAt = "2026-12-21T14:00:00+00:00")
        val later = ConnectionStatus(connected = true, lastSyncAt = "2026-12-21T17:00:00+00:00")
        assertEquals(Instant.parse("2026-12-21T16:20:00.5Z"), lastSync(summary, listOf(earlier)))
        assertEquals(Instant.parse("2026-12-21T17:00:00Z"), lastSync(summary, listOf(earlier, later)))
        // With no web session the accounts are not read: the summary's time alone is shown.
        assertEquals(Instant.parse("2026-12-21T16:20:00.5Z"), lastSync(summary, emptyList()))
        // A server from before last_received_at, and one where nothing has arrived.
        val old = Summary.parse("""{"last_sync_at":"2026-12-21T00:00:00+00:00","coverage_ratio":null,"metrics":[]}""")!!
        assertNull(old.lastReceivedAt)
        assertEquals(Instant.parse("2026-12-21T14:00:00Z"), lastSync(old, listOf(earlier)))
        assertNull(Summary.parse("""{"last_sync_at":null,"last_received_at":null,"coverage_ratio":null,"metrics":[]}""")!!.lastReceivedAt)
        assertNull(lastSync(null, emptyList()))
    }

    @Test fun aSyncTimeIsShownInThePhonesZone() {
        val shown = Instant.parse("2026-12-21T02:30:00Z").shownAsSyncTime(ZoneId.of("America/Denver"), Locale.US)
        assertTrue(shown, shown.contains("Dec 20, 2026") && shown.contains("7:30"))
        assertEquals("Last sync not-a-time", ConnectionStatus(connected = true, lastSyncAt = "not-a-time").lastSyncLine())
        assertNull(ConnectionStatus(connected = true).lastSyncLine())
    }

    @Test fun theSummarysDayIsReadAsWrittenNotAsAnInstant() {
        // Midnight UTC is the evening before in Denver: the day must not move.
        assertEquals(LocalDate.of(2026, 12, 21), Summary("2026-12-21T00:00:00+00:00", null, emptyMap()).dataThrough)
        assertNull(Summary(null, null, emptyMap()).dataThrough)
        assertNull(Summary("soon", null, emptyMap()).dataThrough)
    }

    @Test fun aBlankKeyLeavesItOutSoPromopUsesTheSavedOne() = runTest {
        reply(200, """{"samples_created":1,"duplicates_skipped":0,"start_date":"a","end_date":"b","datasets_failed":[]}""")
        api.garminHistory(base, "   ", remember = false, days = 30)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertFalse(body.has("api_key")); assertEquals(30, body.getInt("days")); assertFalse(body.getBoolean("remember"))
    }

    @Test fun garminHistoryShowsPromopsOwnRefusal() = runTest {
        reply(400, """{"error":"That does not look like a Garmin Connect Personal API key."}""")
        val e = runCatching { api.garminHistory(base, "x", false, 7) }.exceptionOrNull()
        assertTrue(e is ApiException && e.message!!.contains("does not look like"))
    }

    @Test fun theSavedKeyStatusIsReadAndForgotten() = runTest {
        reply(200, """{"can_save":true,"saved":true,"saved_at":"x","last_used_at":null}""")
        assertEquals(GarminKey(canSave = true, saved = true), api.garminKey(base))
        assertEquals("GET", server.takeRequest().method)
        reply(200, """{"can_save":true,"saved":false}""")
        assertEquals(GarminKey(canSave = true, saved = false), api.garminKey(base, forget = true))
        val r = server.takeRequest()
        assertEquals("DELETE", r.method); assertEquals("/api/v1/patient-records/garmin-key/", r.path)
    }
}
