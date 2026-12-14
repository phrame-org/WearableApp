import XCTest
@testable import PromopSync

final class ConnectedAccountsTests: XCTestCase {
    let base = "https://promop.test"

    override func setUp() {
        StubProtocol.seen = []; StubProtocol.handler = nil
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
        let text = try await AccountAPI.syncService(base: base, .whoop)
        XCTAssertEqual(text, "Synced from WHOOP: 12 new values.")
        XCTAssertEqual(StubProtocol.seen.last?.path, "/api/v1/whoop/sync/")
        XCTAssertEqual(StubProtocol.seen.last?.body["person_id"] as? Int, 6)
    }

    func testGarminHistoryIsReadWithThePatientsKeyForTheChosenDays() async throws {
        StubProtocol.handler = { _ in (200, ["samples_created": 42, "duplicates_skipped": 3, "replaced": 0,
            "start_date": "2026-09-15", "end_date": "2026-12-13", "datasets_failed": ["hrv"], "key_saved": true]) }
        let text = try await AccountAPI.garminHistory(base: base, apiKey: "  my-key-123  ", remember: true, days: 90)
        XCTAssertTrue(text.contains("42 new values") && text.contains("3 already there") && text.contains("2026-09-15 to 2026-12-13"))
        XCTAssertTrue(text.contains("did not return HRV") && text.contains("saved for next time"))
        let seen = StubProtocol.seen.first
        XCTAssertEqual(seen?.path, "/api/v1/patient-records/sync-garmin/")
        XCTAssertEqual(seen?.method, "POST")
        XCTAssertEqual(seen?.body["api_key"] as? String, "my-key-123")
        XCTAssertEqual(seen?.body["days"] as? Int, 90)
        XCTAssertEqual(seen?.body["remember"] as? Bool, true)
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
