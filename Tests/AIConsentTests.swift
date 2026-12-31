import XCTest
@testable import PromopSync

@MainActor
final class AIConsentTests: XCTestCase {
    private struct Down: Error {}

    private final class Server {
        var account: String? = "host|u1"
        var answer: AIConsentRead = .answered(AIConsent(available: true, granted: false))
        var writes: [Bool] = []
        var failWrites = false
        var grantedDuring: [Bool] = []
        /// Runs while a read or a write is under way.
        var during: (() async -> Void)?
    }

    private func model(_ server: Server) -> AIConsentModel {
        AIConsentModel(
            account: { server.account },
            read: {
                let answer = server.answer
                await server.during?()
                return answer
            },
            write: { granted in
                server.writes.append(granted)
                await server.during?()
                if server.failWrites { throw Down() }
                return AIConsent(available: true, granted: granted)
            })
    }

    // MARK: reading

    func testReadsTheChoice() {
        func read(_ json: String, _ code: Int = 200) -> AIConsentRead { AIConsentRead.from(Data(json.utf8), code) }
        XCTAssertEqual(read(#"{"available": true, "granted": false}"#),
                       .answered(AIConsent(available: true, granted: false)))
        XCTAssertEqual(read(#"{"available": true, "granted": true}"#),
                       .answered(AIConsent(available: true, granted: true)))
        XCTAssertEqual(read("<html>Not found</html>", 404), .unsupported)
        XCTAssertEqual(read("{}"), .failed)
        XCTAssertEqual(read(#"{"available": true}"#), .failed)
        XCTAssertEqual(read(#"{"available": true, "granted": true}"#, 500), .failed)
    }

    func testOffUntilTheServerSaysOtherwise() async {
        let server = Server()
        let ai = model(server)
        XCTAssertFalse(ai.available)
        XCTAssertFalse(ai.granted)
        await ai.refresh()
        XCTAssertTrue(ai.available)
        XCTAssertFalse(ai.granted)
        XCTAssertEqual(server.writes, [])   // reading never turns it on
    }

    func testNoSwitchOnAnOlderServerOrWhereItIsNotAvailable() async {
        let server = Server()
        let ai = model(server)
        server.answer = .unsupported
        await ai.refresh()
        XCTAssertFalse(ai.available)
        await ai.set(true)
        XCTAssertEqual(server.writes, [])
        server.answer = .answered(AIConsent(available: false, granted: true))
        await ai.refresh()
        XCTAssertFalse(ai.available)
        XCTAssertFalse(ai.granted)
    }

    func testAFailedReadKeepsWhatWasKnown() async {
        let server = Server()
        server.answer = .answered(AIConsent(available: true, granted: true))
        let ai = model(server)
        await ai.refresh()
        server.answer = .failed
        await ai.refresh()
        XCTAssertTrue(ai.granted)
    }

    func testAnotherAccountStartsFromNothing() async {
        let server = Server()
        server.answer = .answered(AIConsent(available: true, granted: true))
        let ai = model(server)
        await ai.refresh()
        server.account = "host|u2"
        server.answer = .failed
        await ai.refresh()
        XCTAssertFalse(ai.granted)
        XCTAssertFalse(ai.available)
    }

    // MARK: changing

    func testTurningOnWaitsForTheServerAndOffDoesNot() async {
        let server = Server()
        let ai = model(server)
        await ai.refresh()

        server.during = { await MainActor.run { server.grantedDuring.append(ai.granted) } }
        await ai.set(true)
        XCTAssertTrue(ai.granted)
        await ai.set(false)
        XCTAssertFalse(ai.granted)

        XCTAssertEqual(server.writes, [true, false])
        XCTAssertEqual(server.grantedDuring, [false, false])
        XCTAssertNil(ai.error)
    }

    func testAFailedSaveChangesNothingAndSaysSo() async {
        let server = Server()
        server.failWrites = true
        let ai = model(server)
        await ai.refresh()
        await ai.set(true)
        XCTAssertFalse(ai.granted)
        XCTAssertNotNil(ai.error)

        server.answer = .answered(AIConsent(available: true, granted: true))
        await ai.refresh()
        await ai.set(false)
        XCTAssertTrue(ai.granted)   // Promop still has it on, and the switch says so
        XCTAssertNotNil(ai.error)
    }

    func testAReadThatBeganBeforeAChangeIsDropped() async {
        let server = Server()
        server.answer = .answered(AIConsent(available: true, granted: true))
        let ai = model(server)
        await ai.refresh()
        // The read holds "on"; the member turns it off before it lands.
        server.during = {
            server.during = nil
            await ai.set(false)
        }
        await ai.refresh()
        XCTAssertFalse(ai.granted)
    }

    func testResetForgetsTheChoice() async {
        let server = Server()
        server.answer = .answered(AIConsent(available: true, granted: true))
        let ai = model(server)
        await ai.refresh()
        ai.reset()
        XCTAssertFalse(ai.available)
        XCTAssertFalse(ai.granted)
    }

    // MARK: disclosure

    func testTheDisclosureNamesWhoReceivesTheData() {
        XCTAssertTrue(AIDisclosure.intro.contains("Anthropic"))
        XCTAssertTrue(AIDisclosure.intro.contains("Claude"))
        XCTAssertTrue(AIDisclosure.notSent.contains("email address"))
        XCTAssertEqual(AIDisclosure.privacyPolicy.scheme, "https")
    }
}
