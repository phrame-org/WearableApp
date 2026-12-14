package org.phrame.promop

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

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
        assertEquals("Synced from WHOOP: 12 new values.", api.syncService(base, Service.WHOOP))
        server.takeRequest()
        val r = server.takeRequest()
        assertEquals("/api/v1/whoop/sync/", r.path)
        assertTrue(r.body.readUtf8().contains("\"person_id\":6"))
    }

    @Test fun garminHistoryIsReadWithThePatientsKeyForTheChosenDays() = runTest {
        reply(200, """{"samples_created":42,"duplicates_skipped":3,"replaced":0,"start_date":"2026-09-15","end_date":"2026-12-13","datasets_failed":["hrv"],"key_saved":true}""")
        val text = api.garminHistory(base, "  my-key-123  ", remember = true, days = 90)
        assertTrue(text.contains("42 new values") && text.contains("3 already there") && text.contains("2026-09-15 to 2026-12-13"))
        assertTrue(text.contains("did not return HRV") && text.contains("saved for next time"))
        val r = server.takeRequest()
        assertEquals("POST", r.method); assertEquals("/api/v1/patient-records/sync-garmin/", r.path)
        val body = JSONObject(r.body.readUtf8())
        assertEquals("my-key-123", body.getString("api_key"))
        assertEquals(90, body.getInt("days")); assertTrue(body.getBoolean("remember"))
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
