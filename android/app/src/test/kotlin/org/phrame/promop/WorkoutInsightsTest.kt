package org.phrame.promop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutInsightsTest {
    private lateinit var server: MockWebServer
    private lateinit var store: MemoryStore
    private lateinit var api: PromopApi
    private lateinit var base: String

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        base = server.url("/").toString().trimEnd('/')
        store = MemoryStore()
        api = PromopApi(store)
    }
    @After fun tearDown() = server.shutdown()

    private fun reply(code: Int, body: String) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    private val full = """{"available": true, "pending": false, "insights": {
        "summary": "Four runs a week, steady.", "recent": " Two hard days in a row. ",
        "tips": [{"kind": "do_more", "text": "Add one strength session."},
                 {"kind": "ease_off", "text": "Take tomorrow easy."},
                 {"kind": "keep_up", "text": "The long run on Sundays."},
                 {"kind": "insight", "text": "Your pace holds on less sleep."}]}}"""

    // decoding

    @Test fun decodesTheTwoSentencesAndTheTypedTips() {
        val a = WorkoutInsightsAnswer.parse(full)
        assertFalse(a.pending)
        assertEquals("Four runs a week, steady.", a.insights!!.summary)
        assertEquals("Two hard days in a row.", a.insights!!.recent)
        assertEquals(listOf(TipKind.DO_MORE, TipKind.EASE_OFF, TipKind.KEEP_UP, TipKind.INSIGHT), a.insights!!.tips.map { it.kind })
        assertEquals("Add one strength session.", a.insights!!.tips.first().text)
    }

    @Test fun everyKindIsNamedInWords() {
        assertEquals(listOf("Do more", "Ease off", "Keep up", "Insight"), TipKind.values().map { it.label })
    }

    @Test fun aTipWithAnUnknownKindOrNoTextIsIgnored() {
        val a = WorkoutInsightsAnswer.parse("""{"available": true, "pending": false, "insights": {"summary": "Steady.", "recent": "",
            "tips": [{"kind": "warning", "text": "x"}, {"kind": "do_more", "text": "  "}, {"kind": "keep_up"},
                     {"text": "no kind"}, "nope", 5, null, {"kind": 3, "text": "y"}, {"kind": "insight", "text": 7},
                     {"kind": "insight", "text": null}, {"kind": "insight", "text": "Kept."}]}}""")
        assertEquals(listOf(WorkoutTip(TipKind.INSIGHT, "Kept.")), a.insights!!.tips)
        assertEquals("", a.insights!!.recent)
    }

    @Test fun noMoreThanFourTipsAreKept() {
        // The server writes at most four; the first four that can be read are shown, whatever arrives.
        val six = (1..6).joinToString(", ") { """{"kind": "insight", "text": "Tip $it."}""" }
        val a = WorkoutInsightsAnswer.parse("""{"available": true, "insights": {"summary": "Steady.", "tips": [{"kind": "nope", "text": "skipped"}, $six]}}""")
        assertEquals(4, INSIGHTS_MAX_TIPS)
        assertEquals(listOf("Tip 1.", "Tip 2.", "Tip 3.", "Tip 4."), a.insights!!.tips.map { it.text })
    }

    @Test fun missingOrWronglyTypedFieldsAreLeftOutNotAnError() {
        // No tips list, `recent` of the wrong type: the summary still shows.
        assertEquals(WorkoutInsightsAnswer(false, WorkoutInsights("Steady.", "", emptyList())),
            WorkoutInsightsAnswer.parse("""{"available": true, "insights": {"summary": "Steady.", "recent": 4, "tips": "none"}}"""))
        // Insights with nothing readable in them are no insights (a null is never the word "null").
        assertNull(WorkoutInsightsAnswer.parse("""{"available": true, "pending": false, "insights": {"summary": null, "tips": []}}""").insights)
        assertNull(WorkoutInsightsAnswer.parse("""{"available": true, "pending": false, "insights": "soon"}""").insights)
    }

    @Test fun nothingToShow() {
        val nothing = WorkoutInsightsAnswer(false, null)
        // No AI key on the deployment: nothing, and nothing to wait for either.
        assertEquals(nothing, WorkoutInsightsAnswer.parse("""{"available": false, "pending": true, "insights": {"summary": "x"}}"""))
        assertEquals(nothing, WorkoutInsightsAnswer.parse("""{"available": true, "pending": false, "insights": null}"""))
        assertEquals(WorkoutInsightsAnswer(true, null), WorkoutInsightsAnswer.parse("""{"available": true, "pending": true, "insights": null}"""))
        listOf("", "[]", "{}", "not json", """{"available": "yes"}""").forEach { assertEquals(it, nothing, WorkoutInsightsAnswer.parse(it)) }
    }

    // the request

    @Test fun tipsAreReadWithThePhonesTokenAndTheReadersZone() = runTest {
        store.userId = "u-1"; store.accessToken = "tok"
        reply(200, full)
        val a = api.workoutInsights(base, "America/Denver")
        assertEquals(4, a!!.insights!!.tips.size)
        val req = server.takeRequest()
        assertEquals("/api/v1/sdk/users/u-1/workout-insights/?tz=America%2FDenver", req.path)
        assertEquals("America/Denver", req.requestUrl!!.queryParameter("tz"))
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertEquals(1, server.requestCount)
    }

    @Test fun aZoneWithAPlusIsNotReadAsASpace() = runTest {
        store.userId = "u-1"; store.accessToken = "tok"
        reply(200, full)
        api.workoutInsights(base, "Etc/GMT+5")
        assertEquals("/api/v1/sdk/users/u-1/workout-insights/?tz=Etc%2FGMT%2B5", server.takeRequest().path)
    }

    @Test fun anOlderServerWithoutTheRouteHasNoTipsAndNoError() = runTest {
        store.userId = "u-1"; store.accessToken = "tok"
        reply(404, "<html>Not found</html>")
        assertNull(api.workoutInsights(base))
        assertEquals(1, server.requestCount)   // the phone-token route alone: no web-session fallback
    }

    @Test fun anExpiredTokenIsRefreshedOnce() = runTest {
        store.userId = "u-1"; store.accessToken = "old"; store.refreshToken = "r"
        reply(401, "{}")
        reply(200, """{"access_token":"new"}""")
        reply(200, full)
        assertNotNull(api.workoutInsights(base)!!.insights)
        assertEquals("Bearer old", server.takeRequest().getHeader("Authorization"))
        assertEquals("/api/v1/token/refresh", server.takeRequest().path)
        assertEquals("Bearer new", server.takeRequest().getHeader("Authorization"))
    }

    @Test fun anyFailureIsNoTipsAndNeverAnError() = runTest {
        // Not connected: nothing is asked.
        assertNull(api.workoutInsights(base))
        assertEquals(0, server.requestCount)
        store.userId = "u-1"; store.accessToken = "tok"
        reply(403, "{}")
        assertNull(api.workoutInsights(base))
        reply(401, "{}")   // no refresh token: signed out
        assertNull(api.workoutInsights(base))
        reply(500, ""); reply(502, "")
        assertNull(api.workoutInsights(base))
        reply(200, "not json")
        assertEquals(WorkoutInsightsAnswer(false, null), api.workoutInsights(base))
        server.shutdown()   // no network
        assertNull(api.workoutInsights(base))
    }

    @Test fun aFailureThatIsNotAnApiExceptionIsNoTipsAndNeverACrash() = runTest {
        store.userId = "u-1"; store.accessToken = "tok"
        // Not an address at all: the request cannot even be built (an IllegalArgumentException, not an ApiException).
        assertNull(api.workoutInsights("not an address"))
        assertEquals(0, server.requestCount)
    }

    @Test fun aCancelledAskIsCancelledAndNotAnAnswerOfNoTips() = runTest {
        store.userId = "u-1"; store.accessToken = "tok"
        server.enqueue(MockResponse().setBody(full).setHeadersDelay(300, java.util.concurrent.TimeUnit.MILLISECONDS))
        var outcome = "still asking"
        val job = launch(Dispatchers.Default) {   // off the test thread, as the app asks off the main one
            outcome = try { "answered: ${api.workoutInsights(base)}" } catch (e: CancellationException) { "cancelled" }
        }
        assertNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))   // the request is out
        job.cancelAndJoin()
        // Null here would reach the loader as "nothing to show" and wipe the panel.
        assertEquals("cancelled", outcome)
    }

    // shown or hidden

    private val old = WorkoutInsights("Old.", "", emptyList())
    private val new = WorkoutInsights("New.", "", emptyList())
    private val writing = WorkoutInsightsAnswer(true, null)

    @Test fun whatAnAnswerLeavesOnScreen() {
        assertEquals(new, WorkoutInsightsAnswer(false, new).shown(old))
        assertEquals(old, writing.shown(old))
        assertNull(writing.shown(null))
        assertNull(WorkoutInsightsAnswer(false, null).shown(old))
    }

    /** Runs the loader over a script of answers (null: the request failed); the last one repeats. */
    private class Run(val asked: Int, val shown: List<WorkoutInsights?>)
    private suspend fun run(script: List<WorkoutInsightsAnswer?>, hasWorkouts: Boolean = true, current: WorkoutInsights? = null): Run {
        var asked = 0
        val shown = mutableListOf<WorkoutInsights?>()
        loadWorkoutInsights(hasWorkouts, current, { "u-1" }, fetch = { script[minOf(asked++, script.lastIndex)] }, show = { shown += it })
        return Run(asked, shown)
    }

    @Test fun withNoWorkoutsNothingIsAskedAndNothingShows() = runTest {
        val r = run(listOf(WorkoutInsightsAnswer(false, new)), hasWorkouts = false, current = old)
        assertEquals(0, r.asked)
        assertEquals(listOf<WorkoutInsights?>(null), r.shown)
    }

    @Test fun aReadyAnswerIsShownAndNotAskedForAgain() = runTest {
        val r = run(listOf(WorkoutInsightsAnswer(false, new)))
        assertEquals(1, r.asked)
        assertEquals(listOf<WorkoutInsights?>(new), r.shown)
        assertEquals(0, currentTime)
    }

    @Test fun aPendingNoteIsAskedForAgainEverySixSecondsUntilItIsWritten() = runTest {
        val r = run(listOf(writing, writing, WorkoutInsightsAnswer(false, new)))
        assertEquals(3, r.asked)
        assertEquals(new, r.shown.last())
        assertEquals(12_000, currentTime)
    }

    @Test fun stillPendingAfterThreeMoreTriesKeepsWhatIsOnScreenAndStops() = runTest {
        val r = run(listOf(writing), current = old)
        assertEquals(4, r.asked)
        assertEquals(listOf<WorkoutInsights?>(old, old, old, old), r.shown)
        assertEquals(18_000, currentTime)
    }

    @Test fun aFailureOrNothingToShowHidesThePanel() = runTest {
        // An older server's 404, a 401/403, no network: the fetch has no answer.
        var r = run(listOf(null), current = old)
        assertEquals(1, r.asked)
        assertEquals(listOf<WorkoutInsights?>(null), r.shown)
        r = run(listOf(WorkoutInsightsAnswer(false, null)), current = old)
        assertEquals(listOf<WorkoutInsights?>(null), r.shown)
        // A failure while waiting for a pending note ends the asking too.
        r = run(listOf(writing, null), current = old)
        assertEquals(2, r.asked)
        assertEquals(listOf(old, null), r.shown)
    }

    // cancelled, or another account

    @Test fun anAskCancelledWhileItIsOutLeavesThePanelAloneAndAsksNoMore() = runTest {
        var asked = 0
        val shown = mutableListOf<WorkoutInsights?>()
        // A newer load or sign-out cancels the job while the request is out.
        val job = launch { loadWorkoutInsights(true, old, { "u-1" }, fetch = { asked++; awaitCancellation() }, show = { shown += it }) }
        runCurrent()
        job.cancelAndJoin()
        advanceUntilIdle()
        assertEquals(1, asked)
        assertTrue(shown.isEmpty())
    }

    @Test fun cancelledDuringTheWaitItDoesNotAskAgain() = runTest {
        var asked = 0
        val shown = mutableListOf<WorkoutInsights?>()
        val job = launch {
            loadWorkoutInsights(true, old, { "u-1" }, fetch = { if (asked++ == 0) writing else WorkoutInsightsAnswer(false, new) }, show = { shown += it })
        }
        advanceTimeBy(3_000)   // half way through the six seconds
        assertEquals(1, asked)
        job.cancelAndJoin()
        advanceUntilIdle()
        assertEquals(1, asked)
        assertEquals(listOf<WorkoutInsights?>(old), shown)   // the pending answer left the panel as it was; nothing after the cancel
    }

    @Test fun anAnswerForAnotherAccountIsDropped() = runTest {
        // The person signed out and another signed in while the request was out.
        var id: String? = "u-1"
        val shown = mutableListOf<WorkoutInsights?>()
        loadWorkoutInsights(true, old, { id }, fetch = { id = "u-2"; WorkoutInsightsAnswer(false, new) }, show = { shown += it })
        assertEquals(listOf<WorkoutInsights?>(null), shown)
        // Signed out, nobody signed in since.
        id = "u-1"; shown.clear()
        loadWorkoutInsights(true, old, { id }, fetch = { id = null; WorkoutInsightsAnswer(false, new) }, show = { shown += it })
        assertEquals(listOf<WorkoutInsights?>(null), shown)
        // The account changed while waiting for a pending note: the next answer is not shown either.
        id = "u-1"; shown.clear()
        var asked = 0
        loadWorkoutInsights(true, null, { id }, show = { shown += it },
            fetch = { if (asked++ == 0) writing else { id = "u-2"; WorkoutInsightsAnswer(false, new) } })
        assertEquals(2, asked)
        assertEquals(listOf<WorkoutInsights?>(null, null), shown)
        // The same account throughout: shown.
        id = "u-1"; shown.clear()
        loadWorkoutInsights(true, old, { id }, fetch = { WorkoutInsightsAnswer(false, new) }, show = { shown += it })
        assertEquals(listOf<WorkoutInsights?>(new), shown)
    }

    // sign-out and a newer load (what the view model's signOut and deleteAccount call)

    @Test fun clearingRemovesTheTipsAndAnAnswerStillOnItsWayNeverShows() = runTest {
        val shown = mutableListOf<WorkoutInsights?>()
        val late = CompletableDeferred<WorkoutInsightsAnswer?>()
        var asked = 0
        val tips = WorkoutTipsLoader(this, { "u-1" }, { if (asked++ == 0) WorkoutInsightsAnswer(false, new) else late.await() }) { shown += it }
        tips.load(base, hasWorkouts = true)
        runCurrent()
        assertEquals(listOf<WorkoutInsights?>(new), shown)
        tips.load(base, hasWorkouts = true)   // a refresh, still out when the person signs out
        runCurrent()
        tips.clear()
        assertEquals(listOf(new, null), shown)
        late.complete(WorkoutInsightsAnswer(false, old))
        advanceUntilIdle()
        assertEquals(listOf(new, null), shown)
        assertEquals(2, asked)
    }

    @Test fun aNewerLoadTakesThePlaceOfTheOneBefore() = runTest {
        val shown = mutableListOf<WorkoutInsights?>()
        val first = CompletableDeferred<WorkoutInsightsAnswer?>()
        var asked = 0
        val tips = WorkoutTipsLoader(this, { "u-1" }, { if (asked++ == 0) first.await() else WorkoutInsightsAnswer(false, new) }) { shown += it }
        tips.load(base, hasWorkouts = true)
        runCurrent()
        tips.load(base, hasWorkouts = true)
        first.complete(WorkoutInsightsAnswer(false, old))   // the older request answers last
        advanceUntilIdle()
        assertEquals(listOf<WorkoutInsights?>(new), shown)
        // Then a refresh that finds no workouts: no panel, and nothing asked.
        tips.load(base, hasWorkouts = false)
        advanceUntilIdle()
        assertEquals(listOf(new, null), shown)
        assertEquals(2, asked)
    }
}
