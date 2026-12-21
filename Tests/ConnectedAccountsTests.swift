import XCTest
@testable import PromopSync

final class ConnectedAccountsTests: XCTestCase {
    let base = "https://promop.test"

    override func setUp() {
        StubProtocol.seen = []; StubProtocol.handler = nil
        PullLog.shared.clear()
        URLProtocol.registerClass(StubProtocol.self)
    }
    override func tearDown() { URLProtocol.unregisterClass(StubProtocol.self) }

    func testOutcomeIsReadFromThePageThatPromopReturnsTo() {
        func parse(_ u: String, _ s: WearableService = .garmin) -> ConnectOutcome? {
            ConnectOutcome.parse(URL(string: u)!, base: base, service: s)
        }
        XCTAssertEqual(parse("https://promop.test/?garmin=connected"), .connected)
        XCTAssertEqual(parse("https://promop.test/?garmin=denied"), .denied)
        XCTAssertEqual(parse("https://promop.test/?garmin=in_use"), .inUse)
        XCTAssertEqual(parse("https://promop.test/?garmin=whatever"), .error)
        XCTAssertEqual(parse("https://promop.test?oura=connected", .oura), .connected)
        XCTAssertNil(parse("https://promop.test/?oura=connected"), "another service's outcome is not this one's")
        XCTAssertNil(parse("https://other.test/?garmin=connected"), "only Promop's own page counts")
        XCTAssertNil(parse("https://promop.test/api/v1/garmin/oauth/callback/?garmin=connected"))
        XCTAssertNil(parse("https://connect.garmin.com/oauth2Confirm"))
    }

    func testConnectionStatusIsRead() async throws {
        StubProtocol.handler = { _ in (200, ["configured": true, "connected": true, "last_sync_at": "2026-12-12T10:00:00Z"]) }
        let st = try await AccountAPI.connection(base: base, .oura)
        XCTAssertEqual(st, ConnectionStatus(configured: true, connected: true, lastSyncAt: "2026-12-12T10:00:00Z"))
        XCTAssertEqual(StubProtocol.seen.first?.path, "/api/v1/oura/connection/")
    }

    func testStartConnectReturnsTheConsentPage() async throws {
        StubProtocol.handler = { _ in (200, ["authorize_url": "https://cloud.ouraring.com/oauth/authorize?x=1"]) }
        let url = try await AccountAPI.startConnect(base: base, .oura)
        XCTAssertEqual(url.host, "cloud.ouraring.com")
        XCTAssertEqual(StubProtocol.seen.first?.method, "POST")
        XCTAssertEqual(StubProtocol.seen.first?.path, "/api/v1/oura/oauth/start/")
    }

    func testStartConnectShowsTheServersRefusal() async {
        StubProtocol.handler = { _ in (403, ["error": "Connect your Oura account from this site, signed in here."]) }
        do { _ = try await AccountAPI.startConnect(base: base, .oura); XCTFail("should throw") }
        catch { XCTAssertTrue(error.localizedDescription.contains("signed in here")) }
    }

    func testDisconnectReportsWhetherTheServiceWasTold() async throws {
        StubProtocol.handler = { _ in (200, ["disconnected": true, "garmin_notified": false]) }
        let told = try await AccountAPI.disconnect(base: base, .garmin)
        XCTAssertFalse(told)
        XCTAssertEqual(StubProtocol.seen.first?.method, "DELETE")
    }

    func testSyncNamesTheOwnRecordAndReportsNewValues() async throws {
        StubProtocol.handler = { req in
            StubProtocol.path(req).hasSuffix("/user/") ? (200, ["user": ["person_id": NSNull(), "own_patient_person_id": 6]])
                : (200, ["samples_created": 12])
        }
        let done = try await AccountAPI.syncService(base: base, .whoop)
        XCTAssertEqual(done, Synced(message: "Synced from WHOOP: 12 new values.", changed: true))
        XCTAssertEqual(StubProtocol.seen.last?.path, "/api/v1/whoop/sync/")
        XCTAssertEqual(StubProtocol.seen.last?.body["person_id"] as? Int, 6)
    }

    func testGarminHistoryIsReadWithThePatientsKeyForTheChosenDays() async throws {
        StubProtocol.handler = { _ in (200, ["samples_created": 42, "duplicates_skipped": 3, "replaced": 0,
            "start_date": "2026-09-15", "end_date": "2026-12-13", "datasets_failed": ["hrv"], "key_saved": true]) }
        let read = try await AccountAPI.garminHistory(base: base, apiKey: "  my-key-123  ", remember: true, days: 90, today: "2026-12-13")
        let text = read.message
        XCTAssertTrue(read.changed)
        XCTAssertTrue(text.contains("42 new values") && text.contains("3 already there") && text.contains("2026-09-15 to 2026-12-13"))
        XCTAssertTrue(text.contains("did not return HRV") && text.contains("saved for next time"))
        let seen = StubProtocol.seen.first
        XCTAssertEqual(seen?.path, "/api/v1/patient-records/sync-garmin/")
        XCTAssertEqual(seen?.method, "POST")
        XCTAssertEqual(seen?.body["api_key"] as? String, "my-key-123")
        XCTAssertEqual(seen?.body["days"] as? Int, 90)
        XCTAssertEqual(seen?.body["remember"] as? Bool, true)
        // The phone's own date, as the website sends: left out, Promop stops at yesterday (#51).
        XCTAssertEqual(seen?.body["end_date"] as? String, "2026-12-13")
    }

    func testTheEndDateIsThePhonesOwnDay() {
        // 02:30 UTC on the 21st is still the 20th in Denver, and the Gregorian date whatever the phone's calendar.
        let at = ISO8601DateFormatter().date(from: "2026-12-21T02:30:00Z")!
        XCTAssertEqual(SyncTime.localDay(at, zone: TimeZone(identifier: "America/Denver")!), "2026-12-20")
        XCTAssertEqual(SyncTime.localDay(at, zone: TimeZone(identifier: "UTC")!), "2026-12-21")
    }

    func testASyncThatStoredNothingIsNotAChange() async throws {
        StubProtocol.handler = { req in
            StubProtocol.path(req).hasSuffix("/user/") ? (200, ["user": ["person_id": 6]])
                : (200, ["skipped": "recent", "samples_created": 0, "replaced": 0])
        }
        let skipped = try await AccountAPI.syncService(base: base, .oura)
        XCTAssertEqual(skipped, Synced(message: "Already synced a moment ago.", changed: false))
        StubProtocol.handler = { req in
            StubProtocol.path(req).hasSuffix("/user/") ? (200, ["user": ["person_id": 6]]) : (200, ["samples_created": 0, "replaced": 4])
        }
        let replaced = try await AccountAPI.syncService(base: base, .oura)
        XCTAssertTrue(replaced.changed, "a day's total replaced is new data too")
    }

    // MARK: Refresh (#50)

    /// Answers by path, since Refresh asks the accounts at the same time.
    private func route(_ answers: [String: (Int, Any)]) {
        StubProtocol.handler = { req in answers[StubProtocol.path(req)] ?? (404, [:]) }
    }
    private func asked(_ path: String) -> [[String: Any]] { StubProtocol.seen.filter { $0.path == path }.map(\.body) }

    func testRefreshSyncsTheConnectedAccountsAndReadsGarminThroughToday() async {
        route(["/api/v1/user/": (200, ["user": ["person_id": 6]]),
               "/api/v1/whoop/sync/": (200, ["samples_created": 3, "replaced": 0]),
               "/api/v1/patient-records/garmin-key/": (200, ["can_save": true, "saved": true]),
               "/api/v1/patient-records/sync-garmin/": (200, ["samples_created": 0, "duplicates_skipped": 9])])
        let changed = await AccountAPI.pull(base: base, connected: [.whoop, .garmin], today: "2026-12-21").changed
        XCTAssertTrue(changed)
        XCTAssertTrue(asked("/api/v1/oura/sync/").isEmpty, "not connected: not asked")
        XCTAssertEqual(asked("/api/v1/whoop/sync/").count, 1)
        let garmin = asked("/api/v1/patient-records/sync-garmin/").first
        XCTAssertEqual(garmin?["days"] as? Int, 2)
        XCTAssertEqual(garmin?["end_date"] as? String, "2026-12-21")
        XCTAssertNil(garmin?["api_key"])
        XCTAssertEqual(garmin?["remember"] as? Bool, false)
    }

    func testRefreshLeavesGarminAloneWithoutASavedKey() async {
        route(["/api/v1/patient-records/garmin-key/": (200, ["can_save": true, "saved": false])])
        let changed = await AccountAPI.pull(base: base, connected: [.garmin]).changed
        XCTAssertFalse(changed)
        XCTAssertEqual(StubProtocol.seen.map(\.path), ["/api/v1/patient-records/garmin-key/"])
    }

    func testRefreshAsksNothingOfAnAccountThatIsNotConnected() async {
        // A disconnected Garmin is not read through a key that is still saved.
        route(["/api/v1/patient-records/garmin-key/": (200, ["can_save": true, "saved": true])])
        let changed = await AccountAPI.pull(base: base, connected: []).changed
        XCTAssertFalse(changed)
        XCTAssertTrue(StubProtocol.seen.isEmpty)
    }

    func testTwoRefreshesAtOnceAskAnAccountOnce() async {
        route(["/api/v1/user/": (200, ["user": ["person_id": 6]]),
               "/api/v1/whoop/sync/": (200, ["samples_created": 1])])
        async let one = AccountAPI.pull(base: base, connected: [.whoop]).changed
        async let two = AccountAPI.pull(base: base, connected: [.whoop]).changed
        let both = await [one, two]
        XCTAssertEqual(both.filter { $0 }.count, 1, "the one that asked reports the new value")
        XCTAssertEqual(asked("/api/v1/whoop/sync/").count, 1)
    }

    func testRefreshIsNotBrokenByARefusedOrFailingSync() async {
        route(["/api/v1/user/": (200, ["user": ["person_id": 6]]),
               "/api/v1/oura/sync/": (429, ["detail": "Request was throttled."]),
               "/api/v1/whoop/sync/": (200, ["samples_created": 1]),
               "/api/v1/patient-records/garmin-key/": (403, [:])])
        let changed = await AccountAPI.pull(base: base, connected: [.oura, .whoop]).changed
        XCTAssertTrue(changed, "WHOOP's new value still counts")
    }

    func testRefreshReadsAnAccountAtMostOnceInFiveMinutes() async {
        route(["/api/v1/user/": (200, ["user": ["person_id": 6]]),
               "/api/v1/whoop/sync/": (200, ["samples_created": 1]),
               "/api/v1/patient-records/garmin-key/": (200, ["saved": true]),
               "/api/v1/patient-records/sync-garmin/": (200, ["samples_created": 2])])
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        func reads() -> Int { asked("/api/v1/whoop/sync/").count + asked("/api/v1/patient-records/sync-garmin/").count }
        let first = await AccountAPI.pull(base: base, connected: [.whoop, .garmin], now: { start }).changed
        XCTAssertTrue(first); XCTAssertEqual(reads(), 2)
        let again = await AccountAPI.pull(base: base, connected: [.whoop, .garmin], now: { start.addingTimeInterval(60) }).changed
        XCTAssertFalse(again); XCTAssertEqual(reads(), 2)
        let later = await AccountAPI.pull(base: base, connected: [.whoop, .garmin], now: { start.addingTimeInterval(60 + AccountAPI.refreshEvery) }).changed
        XCTAssertTrue(later); XCTAssertEqual(reads(), 4)
    }

    func testAReadThatDidNotAnswerIsTriedAgainOnTheNextRefresh() async {
        route(["/api/v1/user/": (200, ["user": ["person_id": 6]]),
               "/api/v1/oura/sync/": (502, [:]),
               "/api/v1/patient-records/garmin-key/": (200, ["saved": false])])
        let failed = await AccountAPI.pull(base: base, connected: [.oura]).changed
        XCTAssertFalse(failed)
        route(["/api/v1/user/": (200, ["user": ["person_id": 6]]),
               "/api/v1/oura/sync/": (200, ["samples_created": 5]),
               "/api/v1/patient-records/garmin-key/": (200, ["saved": false])])
        let worked = await AccountAPI.pull(base: base, connected: [.oura]).changed
        XCTAssertTrue(worked)
        XCTAssertEqual(asked("/api/v1/oura/sync/").count, 2)
    }

    func testConnectionsTellALapsedSessionFromAnAccountThatIsNotConnected() async {
        route(["/api/v1/garmin/connection/": (200, ["configured": true, "connected": false]),
               "/api/v1/oura/connection/": (200, ["configured": true, "connected": true, "last_sync_at": "2026-12-21T09:00:00+00:00"]),
               "/api/v1/whoop/connection/": (503, [:])])
        let some = await AccountAPI.connections(base: base)
        XCTAssertTrue(some.signedIn)
        XCTAssertEqual(some.status[.oura]?.connected, true)
        XCTAssertNil(some.status[.whoop])
        StubProtocol.handler = { _ in (403, ["detail": "Authentication credentials were not provided."]) }
        let none = await AccountAPI.connections(base: base)
        XCTAssertFalse(none.signedIn)
        XCTAssertTrue(none.status.isEmpty)
    }

    // MARK: Last sync (#52)

    func testTheLastSyncIsTheNewestTimeOfAConnectedAccount() {
        let whoop = ConnectionStatus(connected: true, lastSyncAt: "2026-12-21T14:03:22.123456+00:00")
        let oura = ConnectionStatus(connected: true, lastSyncAt: "2026-12-21T09:00:00+00:00")
        let gone = ConnectionStatus(connected: false, lastSyncAt: "2026-12-21T23:00:00+00:00")
        let never = ConnectionStatus(connected: true, lastSyncAt: nil)
        let latest = SyncTime.latest([oura, whoop, gone, never])
        XCTAssertEqual(latest.map { Int($0.timeIntervalSince1970) },
                       Int(ISO8601DateFormatter().date(from: "2026-12-21T14:03:22Z")!.timeIntervalSince1970))
        XCTAssertNil(SyncTime.latest([gone, never]))
        XCTAssertNil(SyncTime.instant("yesterday")); XCTAssertNil(SyncTime.instant(nil))
    }

    func testARefreshThatFoundNothingNewStillReadTheAccount() async {
        // Promop read the account as of now, so its "last sync" moved: the screen reads the times again (#54).
        route(["/api/v1/user/": (200, ["user": ["person_id": 6]]),
               "/api/v1/oura/sync/": (200, ["samples_created": 0, "replaced": 0, "last_sync_at": "2026-12-21T16:00:00+00:00"]),
               "/api/v1/whoop/sync/": (503, ["error": "down"])])
        let read = await AccountAPI.pull(base: base, connected: [.oura])
        XCTAssertEqual(read, Pulled(asked: true, changed: false))
        // Asked within the last five minutes: nothing was asked, so there is nothing to read again.
        let again = await AccountAPI.pull(base: base, connected: [.oura])
        XCTAssertEqual(again, Pulled(asked: false, changed: false))
        // Nor when the account did not answer.
        let down = await AccountAPI.pull(base: base, connected: [.whoop])
        XCTAssertEqual(down, Pulled(asked: false, changed: false))
    }

    func testGarminsTimeIsItsLastPush() async throws {
        // Garmin pushes, so its connection says last_push_at where Oura and WHOOP say last_sync_at (#54).
        StubProtocol.handler = { _ in (200, ["configured": true, "connected": true, "last_push_at": "2026-12-21T15:10:00+00:00"]) }
        let one = try await AccountAPI.connection(base: base, .garmin)
        XCTAssertEqual(one.lastSyncAt, "2026-12-21T15:10:00+00:00")
        let all = await AccountAPI.connections(base: base)
        XCTAssertEqual(all.status[.garmin]?.lastSyncAt, "2026-12-21T15:10:00+00:00")
        StubProtocol.handler = { _ in (200, ["configured": true, "connected": true, "last_push_at": NSNull()]) }
        let never = try await AccountAPI.connection(base: base, .garmin)
        XCTAssertNil(never.lastSyncAt)
    }

    func testLastSyncIsTheNewerOfTheSummarysArrivalAndTheAccountsOwnTimes() throws {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        let body = #"{"last_sync_at":"2026-12-21T00:00:00+00:00","last_received_at":"2026-12-21T16:20:00+00:00","coverage_ratio":null,"metrics":[]}"#
        let summary = try decoder.decode(Summary.self, from: Data(body.utf8))
        XCTAssertEqual(summary.lastReceivedAt, "2026-12-21T16:20:00+00:00")
        let arrived = ISO8601DateFormatter().date(from: "2026-12-21T16:20:00Z")!
        let earlier = ISO8601DateFormatter().date(from: "2026-12-21T14:00:00Z")!
        let later = ISO8601DateFormatter().date(from: "2026-12-21T17:00:00Z")!
        XCTAssertEqual(SyncTime.lastSync(received: summary.lastReceivedAt, accounts: earlier), arrived)
        XCTAssertEqual(SyncTime.lastSync(received: summary.lastReceivedAt, accounts: later), later)
        // With no web session the accounts are not read: the summary's time alone is shown.
        XCTAssertEqual(SyncTime.lastSync(received: summary.lastReceivedAt, accounts: nil), arrived)
        // A server from before last_received_at.
        let old = try decoder.decode(Summary.self, from: Data(#"{"last_sync_at":null,"coverage_ratio":null,"metrics":[]}"#.utf8))
        XCTAssertNil(old.lastReceivedAt)
        XCTAssertEqual(SyncTime.lastSync(received: old.lastReceivedAt, accounts: earlier), earlier)
        XCTAssertNil(SyncTime.lastSync(received: nil, accounts: nil))
    }

    func testAnAccountsLastSyncIsShownAsATimeNotAsSent() {
        let line = ConnectionStatus(connected: true, lastSyncAt: "2026-12-21T14:03:22.123456+00:00").lastSyncLine
        XCTAssertNotNil(line)
        XCTAssertFalse(line!.contains("T14:03:22"), line!)
        XCTAssertEqual(ConnectionStatus(connected: true, lastSyncAt: "not-a-time").lastSyncLine, "Last sync not-a-time")
        XCTAssertNil(ConnectionStatus(connected: true).lastSyncLine)
    }

    func testTheSummarysDayIsReadAsWrittenNotAsAnInstant() {
        // Midnight UTC is the evening before in Denver: the day must not move.
        XCTAssertEqual(SyncTime.day("2026-12-21T00:00:00+00:00"), DateComponents(year: 2026, month: 12, day: 21))
        XCTAssertNil(SyncTime.day(nil)); XCTAssertNil(SyncTime.day("soon")); XCTAssertNil(SyncTime.day("2026-13-41T00:00"))
        XCTAssertNotNil(SyncTime.shownDay("2026-12-21T00:00:00+00:00"))
    }

    func testABlankKeyLeavesItOutSoPromopUsesTheSavedOne() async throws {
        StubProtocol.handler = { _ in (200, ["samples_created": 1, "duplicates_skipped": 0, "start_date": "a", "end_date": "b", "datasets_failed": []]) }
        _ = try await AccountAPI.garminHistory(base: base, apiKey: "   ", remember: false, days: 30)
        let seen = StubProtocol.seen.first
        XCTAssertNil(seen?.body["api_key"])
        XCTAssertEqual(seen?.body["days"] as? Int, 30)
        XCTAssertEqual(seen?.body["remember"] as? Bool, false)
    }

    func testGarminHistoryShowsPromopsOwnRefusal() async {
        StubProtocol.handler = { _ in (400, ["error": "That does not look like a Garmin Connect Personal API key."]) }
        do { _ = try await AccountAPI.garminHistory(base: base, apiKey: "x", remember: false, days: 7); XCTFail("should throw") }
        catch { XCTAssertTrue(error.localizedDescription.contains("does not look like")) }
    }

    func testTheSavedKeyStatusIsReadAndForgotten() async throws {
        StubProtocol.handler = { _ in (200, ["can_save": true, "saved": true]) }
        let k = try await AccountAPI.garminKey(base: base)
        XCTAssertEqual(k, GarminKey(canSave: true, saved: true))
        XCTAssertEqual(StubProtocol.seen.first?.method ?? "GET", "GET")
        StubProtocol.handler = { _ in (200, ["can_save": true, "saved": false]) }
        let gone = try await AccountAPI.garminKey(base: base, forget: true)
        XCTAssertEqual(gone, GarminKey(canSave: true, saved: false))
        XCTAssertEqual(StubProtocol.seen.last?.method, "DELETE")
        XCTAssertEqual(StubProtocol.seen.last?.path, "/api/v1/patient-records/garmin-key/")
    }
}
