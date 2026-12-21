import XCTest
@testable import PromopSync

final class WorkoutInsightsTests: XCTestCase {
    private func answer(_ json: String) -> WorkoutInsightsAnswer { WorkoutInsightsAnswer.parse(Data(json.utf8)) }

    private let full = """
    {"available": true, "pending": false, "insights": {
      "summary": "Four runs a week, steady.", "recent": " Two hard days in a row. ",
      "tips": [{"kind": "do_more", "text": "Add one strength session."},
               {"kind": "ease_off", "text": "Take tomorrow easy."},
               {"kind": "keep_up", "text": "The long run on Sundays."},
               {"kind": "insight", "text": "Your pace holds on less sleep."}]}}
    """

    // MARK: decoding

    func testDecodesTheTwoSentencesAndTheTypedTips() {
        let a = answer(full)
        XCTAssertFalse(a.pending)
        XCTAssertEqual(a.insights?.summary, "Four runs a week, steady.")
        XCTAssertEqual(a.insights?.recent, "Two hard days in a row.")
        XCTAssertEqual(a.insights?.tips.map(\.kind), [.doMore, .easeOff, .keepUp, .insight])
        XCTAssertEqual(a.insights?.tips.first?.text, "Add one strength session.")
    }

    func testEveryKindIsNamedInWords() {
        XCTAssertEqual(WorkoutInsights.Kind.allCases.map(\.label), ["Do more", "Ease off", "Keep up", "Insight"])
    }

    func testATipWithAnUnknownKindOrNoTextIsIgnored() {
        let a = answer("""
        {"available": true, "pending": false, "insights": {"summary": "Steady.", "recent": "",
          "tips": [{"kind": "warning", "text": "x"}, {"kind": "do_more", "text": "  "}, {"kind": "keep_up"},
                   {"text": "no kind"}, "nope", 5, null, {"kind": 3, "text": "y"}, {"kind": "insight", "text": 7},
                   {"kind": "insight", "text": "Kept."}]}}
        """)
        XCTAssertEqual(a.insights?.tips, [WorkoutInsights.Tip(kind: .insight, text: "Kept.")])
        XCTAssertEqual(a.insights?.recent, "")
    }

    func testMissingOrWronglyTypedFieldsAreLeftOutNotAnError() {
        // No tips list, `recent` of the wrong type: the summary still shows.
        let a = answer(#"{"available": true, "insights": {"summary": "Steady.", "recent": 4, "tips": "none"}}"#)
        XCTAssertEqual(a, WorkoutInsightsAnswer(pending: false, insights: WorkoutInsights(summary: "Steady.", recent: "", tips: [])))
        // Insights with nothing readable in them are no insights.
        XCTAssertNil(answer(#"{"available": true, "pending": false, "insights": {"summary": null, "tips": []}}"#).insights)
        XCTAssertNil(answer(#"{"available": true, "pending": false, "insights": "soon"}"#).insights)
    }

    func testNothingToShow() {
        // No AI key on the deployment: nothing, and nothing to wait for either.
        XCTAssertEqual(answer(#"{"available": false, "pending": true, "insights": {"summary": "x"}}"#),
                       WorkoutInsightsAnswer(pending: false, insights: nil))
        XCTAssertEqual(answer(#"{"available": true, "pending": false, "insights": null}"#),
                       WorkoutInsightsAnswer(pending: false, insights: nil))
        XCTAssertEqual(answer(#"{"available": true, "pending": true, "insights": null}"#),
                       WorkoutInsightsAnswer(pending: true, insights: nil))
        for junk in ["", "[]", "{}", "not json", #"{"available": "yes"}"#] {
            XCTAssertEqual(answer(junk), WorkoutInsightsAnswer(pending: false, insights: nil), junk)
        }
    }

    // MARK: the request

    func testTheReadersZoneIsSentAsAQuery() {
        XCTAssertEqual(PromopAPI.workoutInsightsPath(zone: "America/Denver"), "workout-insights/?tz=America/Denver")
        XCTAssertEqual(PromopAPI.workoutInsightsPath(zone: "Etc/GMT+5"), "workout-insights/?tz=Etc/GMT%2B5")
        XCTAssertEqual(PromopAPI.workoutInsightsPath(zone: ""), "workout-insights/")
    }

    // MARK: shown or hidden

    private let old = WorkoutInsights(summary: "Old.", recent: "", tips: [])
    private let new = WorkoutInsights(summary: "New.", recent: "", tips: [])

    func testWhatAnAnswerLeavesOnScreen() {
        XCTAssertEqual(WorkoutInsightsAnswer(pending: false, insights: new).shown(over: old), new)
        XCTAssertEqual(WorkoutInsightsAnswer(pending: true, insights: nil).shown(over: old), old)
        XCTAssertNil(WorkoutInsightsAnswer(pending: true, insights: nil).shown(over: nil))
        XCTAssertNil(WorkoutInsightsAnswer(pending: false, insights: nil).shown(over: old))
    }

    /// Runs the loader over a script of answers (nil: the request failed) and reports what it did.
    @MainActor
    private func run(hasWorkouts: Bool = true, current: WorkoutInsights? = nil,
                     _ script: [WorkoutInsightsAnswer?]) async -> (asked: Int, pauses: Int, shown: [WorkoutInsights?]) {
        var asked = 0, pauses = 0
        var shown: [WorkoutInsights?] = []
        await WorkoutInsightsLoader.run(hasWorkouts: hasWorkouts, current: current, fetch: {
            defer { asked += 1 }
            return asked < script.count ? script[asked] : script.last ?? nil
        }, pause: { pauses += 1 }, show: { shown.append($0) })
        return (asked, pauses, shown)
    }

    @MainActor
    func testWithNoWorkoutsNothingIsAskedAndNothingShows() async {
        let r = await run(hasWorkouts: false, current: old, [WorkoutInsightsAnswer(pending: false, insights: new)])
        XCTAssertEqual(r.asked, 0)
        XCTAssertEqual(r.shown, [nil])
    }

    @MainActor
    func testAReadyAnswerIsShownAndNotAskedForAgain() async {
        let r = await run([WorkoutInsightsAnswer(pending: false, insights: new)])
        XCTAssertEqual(r.asked, 1)
        XCTAssertEqual(r.pauses, 0)
        XCTAssertEqual(r.shown, [new])
    }

    @MainActor
    func testAPendingNoteIsAskedForAgainUntilItIsWritten() async {
        let r = await run([WorkoutInsightsAnswer(pending: true, insights: nil), WorkoutInsightsAnswer(pending: true, insights: nil),
                           WorkoutInsightsAnswer(pending: false, insights: new)])
        XCTAssertEqual(r.asked, 3)
        XCTAssertEqual(r.pauses, 2)
        XCTAssertEqual(r.shown.last, new)
    }

    @MainActor
    func testStillPendingAfterThreeMoreTriesKeepsWhatIsOnScreenAndStops() async {
        let r = await run(current: old, [WorkoutInsightsAnswer(pending: true, insights: nil)])
        XCTAssertEqual(r.asked, 1 + WorkoutInsightsLoader.retries)
        XCTAssertEqual(r.asked, 4)
        XCTAssertEqual(r.pauses, 3)
        XCTAssertEqual(r.shown, [old, old, old, old])
    }

    @MainActor
    func testAFailureOrNothingToShowHidesThePanel() async {
        // An older server's 404, a 401/403, no network: the fetch has no answer.
        var r = await run(current: old, [nil])
        XCTAssertEqual(r.asked, 1)
        XCTAssertEqual(r.shown, [nil])
        r = await run(current: old, [WorkoutInsightsAnswer(pending: false, insights: nil)])
        XCTAssertEqual(r.shown, [nil])
        // A failure while waiting for a pending note ends the asking too.
        r = await run(current: old, [WorkoutInsightsAnswer(pending: true, insights: nil), nil])
        XCTAssertEqual(r.asked, 2)
        XCTAssertEqual(r.shown, [old, nil])
    }

    func testTheWaitBetweenTriesIsSixSeconds() {
        XCTAssertEqual(WorkoutInsightsLoader.retryDelay, 6_000_000_000)
    }
}
