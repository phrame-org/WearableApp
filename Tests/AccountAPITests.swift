import XCTest
@testable import PromopSync

/// Answers every request from a closure, so the account flow is tested without a server.
final class StubProtocol: URLProtocol {
    static var handler: ((URLRequest) -> (Int, Any))?
    static var seen: [(path: String, method: String, body: [String: Any])] = []
    /// Refresh asks the accounts at the same time, so requests can arrive together.
    private static let lock = NSLock()

    /// The request path with its trailing slash (`URL.path` drops it, and Django needs it).
    static func path(_ r: URLRequest) -> String { URLComponents(url: r.url!, resolvingAgainstBaseURL: false)!.path }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        let req = request
        var body: [String: Any] = [:]
        if let stream = req.httpBodyStream {
            stream.open(); defer { stream.close() }
            var data = Data(); var buf = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable { let n = stream.read(&buf, maxLength: buf.count); if n <= 0 { break }; data.append(buf, count: n) }
            body = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        } else if let data = req.httpBody {
            body = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        }
        Self.lock.lock()
        Self.seen.append((URLComponents(url: req.url!, resolvingAgainstBaseURL: false)!.path, req.httpMethod ?? "GET", body))
        Self.lock.unlock()
        let (code, json) = Self.handler?(req) ?? (500, [:])
        let data = (try? JSONSerialization.data(withJSONObject: json)) ?? Data()
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: req.url!, statusCode: code, httpVersion: nil, headerFields: nil)!,
                            cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: data)
        client?.urlProtocolDidFinishLoading(self)
    }
}

final class AccountAPITests: XCTestCase {
    let base = "https://promop.test"
    let org = Organization(name: "Demo", slug: "demo")

    override func setUp() {
        URLProtocol.registerClass(StubProtocol.self)
        StubProtocol.seen = []
        StubProtocol.handler = nil
    }
    override func tearDown() { URLProtocol.unregisterClass(StubProtocol.self) }

    // MARK: delete account

    func testDeleteAccountSendsConfirmation() async throws {
        StubProtocol.handler = { _ in (200, ["detail": "deleted"]) }
        try await AccountAPI.deleteAccount(base: base)
        let call = try XCTUnwrap(StubProtocol.seen.last)
        XCTAssertEqual(call.method, "DELETE")
        XCTAssertEqual(call.path, "/api/patient-info/me/")
        XCTAssertEqual(call.body["confirm"] as? String, "DELETE")
    }

    func testDeleteAccountThrowsWhenServerRefuses() async {
        StubProtocol.handler = { _ in (403, ["detail": "Only patients can delete their own account."]) }
        do { try await AccountAPI.deleteAccount(base: base); XCTFail("should throw") }
        catch { XCTAssertFalse(error.localizedDescription.isEmpty) }
    }

    // MARK: server address

    func testDefaultServerIsProduction() {
        XCTAssertEqual(AccountAPI.defaultHost, "https://promop.phrame.org")
    }

    func testNormalizedAcceptsPickedServers() {
        XCTAssertEqual(AccountAPI.normalized("promop.example.org"), "https://promop.example.org")
        XCTAssertEqual(AccountAPI.normalized("  https://promop.example.org/ "), "https://promop.example.org")
        XCTAssertEqual(AccountAPI.normalized("http://localhost:8000"), "http://localhost:8000")
    }

    func testNormalizedRejectsJunk() {
        XCTAssertNil(AccountAPI.normalized(""))
        XCTAssertNil(AccountAPI.normalized("   "))
        XCTAssertNil(AccountAPI.normalized("ftp://promop.example.org"))
        XCTAssertNil(AccountAPI.normalized("https://"))
    }

    func testOrganizationsRejectsNonPromopServer() async {
        StubProtocol.handler = { _ in (404, ["x": 1]) }
        do { _ = try await AccountAPI.organizations(base); XCTFail("should throw") }
        catch { XCTAssertTrue(error.localizedDescription.contains("Promop")) }
    }

    func testOrganizationsDecodes() async throws {
        StubProtocol.handler = { _ in (200, [["name": "Demo", "slug": "demo"]]) }
        let orgs = try await AccountAPI.organizations(base)
        XCTAssertEqual(orgs, [org])
    }

    // MARK: sign up

    func testSignUpPostsToOrgAndAsksForVerification() async throws {
        StubProtocol.handler = { _ in (201, ["person_id": 7, "email_verification_required": true]) }
        let out = try await AccountAPI.signUp(base: base, org: org, email: "a@b.org", password: "pw",
                                              givenName: "A", familyName: "B")
        guard case .verifyEmail = out else { return XCTFail("expected verifyEmail") }
        let call = try XCTUnwrap(StubProtocol.seen.first)
        XCTAssertEqual(call.path, "/api/v1/orgs/demo/patient-signup/")
        XCTAssertEqual(call.method, "POST")
        XCTAssertEqual(call.body["email"] as? String, "a@b.org")
        XCTAssertEqual(call.body["given_name"] as? String, "A")
        XCTAssertEqual(call.body["own_app"] as? Bool, true)
    }

    func testSignUpShowsFieldErrorsFromServer() async {
        StubProtocol.handler = { _ in (400, ["errors": ["password": ["Too short."]]]) }
        do {
            _ = try await AccountAPI.signUp(base: base, org: org, email: "a@b.org", password: "x", givenName: "", familyName: "")
            XCTFail("should throw")
        } catch { XCTAssertEqual(error.localizedDescription, "Too short.") }
    }

    func testSignUpExistingEmailSaysLogIn() async {
        StubProtocol.handler = { _ in (409, ["error": "An account with this email already exists. Please log in instead."]) }
        do {
            _ = try await AccountAPI.signUp(base: base, org: org, email: "a@b.org", password: "pw", givenName: "", familyName: "")
            XCTFail("should throw")
        } catch { XCTAssertTrue(error.localizedDescription.contains("log in")) }
    }

    // MARK: sign in and the patient record

    func testSignInThenEnsuresPatientRecord() async throws {
        StubProtocol.handler = { req in
            StubProtocol.path(req).hasSuffix("/user/") ? (200, ["user": ["person_id": 42, "is_patient": true]]) : (200, ["message": "ok"])
        }
        try await AccountAPI.signIn(base: base, email: "a@b.org", password: "pw")
        XCTAssertEqual(StubProtocol.seen.map(\.path), ["/api/v1/auth/login/", "/api/v1/user/"])
        XCTAssertEqual(StubProtocol.seen[0].body["username"] as? String, "a@b.org")
    }

    func testSignInWrongPassword() async {
        StubProtocol.handler = { _ in (401, ["error": "Invalid credentials"]) }
        do { try await AccountAPI.signIn(base: base, email: "a@b.org", password: "bad"); XCTFail("should throw") }
        catch { XCTAssertEqual(error.localizedDescription, "Email or password is not right.") }
        XCTAssertEqual(StubProtocol.seen.count, 1, "must not ask for a record after a failed login")
    }

    func testSignInUnverifiedEmailShowsServerMessage() async {
        StubProtocol.handler = { _ in (403, ["error": "Please verify your email address before signing in.", "code": "email_not_verified"]) }
        do { try await AccountAPI.signIn(base: base, email: "a@b.org", password: "pw"); XCTFail("should throw") }
        catch { XCTAssertTrue(error.localizedDescription.contains("verify your email")) }
    }

    func testStaffWithOwnPatientRecordIsAccepted() async throws {
        StubProtocol.handler = { req in
            StubProtocol.path(req).hasSuffix("/user/") ? (200, ["user": ["person_id": NSNull(), "own_patient_person_id": 6]]) : (200, [:])
        }
        try await AccountAPI.signIn(base: base, email: "staff@b.org", password: "pw")
    }

    func testSignInWithoutPatientRecordIsRefused() async {
        StubProtocol.handler = { req in
            StubProtocol.path(req).hasSuffix("/user/") ? (200, ["user": ["person_id": NSNull()]]) : (200, [:])
        }
        do { try await AccountAPI.signIn(base: base, email: "doc@b.org", password: "pw"); XCTFail("should throw") }
        catch { XCTAssertTrue(error.localizedDescription.contains("no patient record")) }
    }

    // MARK: forgot password

    func testPasswordResetPostsTheEmail() async throws {
        StubProtocol.handler = { _ in (200, ["detail": "If an account exists with that email, a reset link has been sent."]) }
        try await AccountAPI.requestPasswordReset(base: base, email: "a@b.org")
        XCTAssertEqual(StubProtocol.seen[0].path, "/api/v1/auth/request-reset/")
        XCTAssertEqual(StubProtocol.seen[0].body["email"] as? String, "a@b.org")
    }

    func testPasswordResetTooManyTries() async {
        StubProtocol.handler = { _ in (429, [:]) }
        do { try await AccountAPI.requestPasswordReset(base: base, email: "a@b.org"); XCTFail("should throw") }
        catch { XCTAssertTrue(error.localizedDescription.contains("Too many")) }
    }

    // MARK: wearable code

    func testMakeCodeSendsTimeZoneAndReturnsCode() async throws {
        StubProtocol.handler = { _ in (201, ["code": "ABCD1234"]) }
        let code = try await AccountAPI.makeCode(base: base)
        XCTAssertEqual(code, "ABCD1234")
        XCTAssertEqual(StubProtocol.seen[0].path, "/api/v1/open-wearables/invitation-code/")
        XCTAssertEqual(StubProtocol.seen[0].body["time_zone"] as? String, TimeZone.current.identifier)
    }

    func testMakeCodeNotSignedIn() async {
        StubProtocol.handler = { _ in (403, [:]) }
        do { _ = try await AccountAPI.makeCode(base: base); XCTFail("should throw") }
        catch { XCTAssertTrue(error.localizedDescription.contains("Sign in again")) }
    }

    func testFailureMessages() {
        XCTAssertEqual(AccountAPI.failure(Data("{}".utf8), 429), "Too many tries. Wait a few minutes and try again.")
        XCTAssertEqual(AccountAPI.failure(Data("nope".utf8), 500), "Promop answered 500.")
    }

    func testParseNotesReadsThePhoneTokenAnswerAndIsEmptyWhenOff() throws {
        let on = try JSONSerialization.data(withJSONObject: ["available": true,
            "sections": ["sleep": ["summary": "Sleep is steady.", "recommendations": ["Go to bed earlier"]]]])
        XCTAssertEqual(AccountAPI.parseNotes(on)["sleep"],
                       SectionNote(summary: "Sleep is steady.", recommendations: ["Go to bed earlier"]))
        let off = try JSONSerialization.data(withJSONObject: ["available": false, "sections": [String: Any]()])
        XCTAssertTrue(AccountAPI.parseNotes(off).isEmpty)
        XCTAssertTrue(AccountAPI.parseNotes(Data("nope".utf8)).isEmpty)
    }

    func testSectionNotesDecodeAndAreEmptyWhenOff() async throws {
        var available = true
        StubProtocol.handler = { r in
            if StubProtocol.path(r) == "/api/v1/user/" { return (200, ["user": ["own_patient_person_id": 42]]) }
            let on: [String: Any] = ["available": true, "sections": ["sleep": ["summary": "Sleep is steady.", "recommendations": ["Go to bed earlier"]]]]
            let off: [String: Any] = ["available": false]
            return (200, available ? on : off)
        }
        let notes = try await AccountAPI.sectionNotes(base: base)
        XCTAssertEqual(notes["sleep"], SectionNote(summary: "Sleep is steady.", recommendations: ["Go to bed earlier"]))
        XCTAssertEqual(StubProtocol.seen.last?.path, "/api/v1/patient-records/42/wearable-summaries/")
        available = false
        let off = try await AccountAPI.sectionNotes(base: base)
        XCTAssertTrue(off.isEmpty)
    }
}
