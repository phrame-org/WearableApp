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

    func testFullSyncAsksPromopForNinetyDaysOfGarminHistory() async throws {
        StubProtocol.handler = { _ in (202, ["requested": ["dailies", "sleeps", "hrv"], "failed": [], "days": 85, "minutes": 4]) }
        let text = try await AccountAPI.fullSync(base: base, .garmin)
        XCTAssertTrue(text.contains("85 days") && text.contains("3 kinds") && text.contains("about 4 minutes"))
        XCTAssertEqual(StubProtocol.seen.first?.path, "/api/v1/garmin/backfill/")
        XCTAssertEqual(StubProtocol.seen.first?.method, "POST")
        XCTAssertEqual(StubProtocol.seen.first?.body["days"] as? Int, 90)
    }

    func testFullSyncExplainsAServerThatCannotYet() async {
        StubProtocol.handler = { _ in (404, [:]) }
        do { _ = try await AccountAPI.fullSync(base: base, .garmin); XCTFail("should throw") }
        catch { XCTAssertTrue(error.localizedDescription.contains("not been updated")) }
    }

    func testOnlyGarminHasAFullSync() async {
        do { _ = try await AccountAPI.fullSync(base: base, .oura); XCTFail("should throw") }
        catch { XCTAssertTrue(StubProtocol.seen.isEmpty) }
    }

    func testEachDeviceHasItsOwnColourOnEveryTile() {
        XCTAssertNotEqual(SourceColor.of("Oura"), SourceColor.of("Whoop"))
        XCTAssertNotEqual(SourceColor.of("Garmin"), SourceColor.of("Oura"))
        XCTAssertEqual(SourceColor.of("OURA"), SourceColor.of("oura"))
    }
}
