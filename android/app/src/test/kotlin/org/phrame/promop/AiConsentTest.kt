package org.phrame.promop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiConsentTest {
    private lateinit var server: MockWebServer
    private lateinit var store: MemoryStore
    private lateinit var api: PromopApi
    private lateinit var base: String

    private val off = AiConsentRead.Answered(AiConsent(available = true, granted = false))
    private val on = AiConsentRead.Answered(AiConsent(available = true, granted = true))

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        base = server.url("/").toString().trimEnd('/')
        store = MemoryStore().apply { userId = "u-1"; accessToken = "tok"; refreshToken = "ref" }
        api = PromopApi(store)
    }
    @After fun tearDown() = server.shutdown()

    private fun reply(code: Int, body: String) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    // the requests

    @Test fun choiceIsReadWithThePhonesToken() = runTest {
        reply(200, """{"available": true, "granted": false}""")
        assertEquals(off, api.aiConsent(base))
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/v1/sdk/users/u-1/ai-consent/", req.path)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
    }

    @Test fun choiceIsSavedWithAPost() = runTest {
        reply(200, """{"available": true, "granted": true}""")
        assertEquals(AiConsent(true, true), api.setAiConsent(base, true))
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/sdk/users/u-1/ai-consent/", req.path)
        assertTrue(JSONObject(req.body.readUtf8()).getBoolean("granted"))
    }

    @Test fun anExpiredTokenIsRefreshedForTheSave() = runTest {
        reply(401, "{}")
        reply(200, """{"access_token": "new"}""")
        reply(200, """{"available": true, "granted": false}""")
        assertEquals(AiConsent(true, false), api.setAiConsent(base, false))
        server.takeRequest(); server.takeRequest()
        val again = server.takeRequest()
        assertEquals("Bearer new", again.getHeader("Authorization"))
        assertEquals(false, JSONObject(again.body.readUtf8()).getBoolean("granted"))
    }

    @Test fun anOlderServerHasNoChoiceAndASaveFails() = runTest {
        reply(404, "<html>Not found</html>")
        assertEquals(AiConsentRead.Unsupported, api.aiConsent(base))
        reply(404, "<html>Not found</html>")
        assertTrue(runCatching { api.setAiConsent(base, true) }.exceptionOrNull() is ApiException)
    }

    @Test fun anUnreadableAnswerIsAFailureNotAChoice() {
        listOf("", "{}", """{"available": true}""", """{"available": "yes", "granted": true}""").forEach {
            assertEquals(it, AiConsentRead.Failed, AiConsentRead.from(200, it))
        }
        assertEquals(AiConsentRead.Failed, AiConsentRead.from(403, """{"available": true, "granted": true}"""))
    }

    // what the screens see

    private class Fake(var answer: AiConsentRead) {
        var account: String? = "u-1"
        val writes = mutableListOf<Boolean>()
        var hold: CompletableDeferred<Unit>? = null
        var failWrites = false
        val model = AiConsentModel({ account }, { val a = answer; hold?.await(); a }, { granted ->
            writes += granted
            hold?.await()
            if (failWrites) throw ApiException("down")
            AiConsent(true, granted)
        })
    }

    @Test fun offUntilTheServerSaysOtherwiseAndReadingNeverTurnsItOn() = runTest {
        val f = Fake(off)
        assertFalse(f.model.available); assertFalse(f.model.granted)
        f.model.refresh()
        assertTrue(f.model.available); assertFalse(f.model.granted)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun noSwitchOnAnOlderServerOrWhereItIsNotAvailable() = runTest {
        val f = Fake(AiConsentRead.Unsupported)
        f.model.refresh()
        assertFalse(f.model.available)
        f.model.set(true)
        assertTrue(f.writes.isEmpty())
        f.answer = AiConsentRead.Answered(AiConsent(available = false, granted = true))
        f.model.refresh()
        assertFalse(f.model.available); assertFalse(f.model.granted)
    }

    @Test fun aFailedReadKeepsWhatWasKnownButNotForAnotherAccount() = runTest {
        val f = Fake(on)
        f.model.refresh()
        f.answer = AiConsentRead.Failed
        f.model.refresh()
        assertTrue(f.model.granted)
        f.account = "u-2"
        f.model.refresh()
        assertFalse(f.model.granted); assertFalse(f.model.available)
    }

    @Test fun turningOnWaitsForTheServerAndOffDoesNot() = runTest {
        val f = Fake(off)
        f.model.refresh()
        f.hold = CompletableDeferred()
        val turnOn = launch { f.model.set(true) }
        runCurrent()
        assertFalse(f.model.granted); assertTrue(f.model.saving)
        f.hold!!.complete(Unit); turnOn.join()
        assertTrue(f.model.granted)

        f.hold = CompletableDeferred()
        val turnOff = launch { f.model.set(false) }
        runCurrent()
        assertFalse(f.model.granted); assertTrue(f.model.saving)
        f.hold!!.complete(Unit); turnOff.join()
        assertFalse(f.model.granted); assertFalse(f.model.saving)
        assertEquals(listOf(true, false), f.writes)
    }

    @Test fun aFailedSaveChangesNothingAndSaysSo() = runTest {
        val f = Fake(on)
        f.model.refresh()
        f.failWrites = true
        f.model.set(false)
        assertTrue(f.model.granted)   // Promop still has it on, and the switch says so
        assertTrue(f.model.error.isNotEmpty())
    }

    @Test fun aReadThatBeganBeforeAChangeIsDropped() = runTest {
        val f = Fake(on)
        f.model.refresh()
        val hold = CompletableDeferred<Unit>()
        f.hold = hold
        val stale = launch { f.model.refresh() }   // holds "on"
        runCurrent()
        f.hold = null
        f.model.set(false)
        hold.complete(Unit); stale.join()
        assertFalse(f.model.granted)
    }

    @Test fun resetForgetsTheChoice() = runTest {
        val f = Fake(on)
        f.model.refresh()
        f.model.reset()
        assertFalse(f.model.available); assertFalse(f.model.granted)
    }

    @Test fun theDisclosureNamesWhoReceivesTheData() {
        assertTrue(AiDisclosure.INTRO.contains("Anthropic") && AiDisclosure.INTRO.contains("Claude"))
        assertTrue(AiDisclosure.NOT_SENT.contains("email address"))
        assertTrue(AiDisclosure.PRIVACY_POLICY.startsWith("https://"))
    }
}
