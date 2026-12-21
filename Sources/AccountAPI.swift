import Foundation

/// A member's account on a Promop server: sign up, sign in, and a patient record to attach
/// the phone to. Promop signs the member in with a session cookie (kept by `URLSession.shared`);
/// the cookie is only used to ask for a one-time code, which the app then redeems for the
/// SDK's own tokens, exactly as when a patient makes a code on the web Wearables tab.
struct Organization: Decodable, Identifiable, Hashable {
    let name: String
    let slug: String
    var id: String { slug }
}

enum AccountError: LocalizedError {
    case message(String)
    var errorDescription: String? {
        if case .message(let m) = self { return m }
        return nil
    }
}

enum SignUpOutcome {
    /// The server made the account and its patient record, and wants the email verified first.
    case verifyEmail
    /// The account is ready to sign in.
    case ready
}

enum AccountAPI {
    static let defaultHost = "https://promop.phrame.org"

    /// The host as typed, made into a base URL string, or nil when it is not an http(s) address.
    /// A bare name such as `promop.example.org` is taken as https.
    static func normalized(_ host: String) -> String? {
        var s = host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty else { return nil }
        if !s.contains("://") { s = "https://" + s }
        while s.hasSuffix("/") { s.removeLast() }
        guard let comps = URLComponents(string: s), let scheme = comps.scheme?.lowercased(),
              scheme == "https" || scheme == "http", let h = comps.host, !h.isEmpty else { return nil }
        return s
    }

    // MARK: Server

    /// Checks that the address is a Promop server before the member types a password into it.
    static func checkServer(_ base: String) async throws {
        _ = try await organizations(base)
    }

    static func organizations(_ base: String) async throws -> [Organization] {
        let (data, code) = try await send(base, "/api/v1/orgs/signup-directory/", method: "GET")
        guard code == 200, let orgs = try? JSONDecoder().decode([Organization].self, from: data) else {
            throw AccountError.message("That address did not answer like a Promop server (\(code)).")
        }
        return orgs
    }

    // MARK: Account

    static func signUp(base: String, org: Organization, email: String, password: String,
                       givenName: String, familyName: String) async throws -> SignUpOutcome {
        let (data, code) = try await send(base, "/api/v1/orgs/\(org.slug)/patient-signup/", body: [
            "email": email, "password": password,
            "given_name": givenName, "family_name": familyName, "own_app": true,
        ])
        guard code == 201 || code == 200 else { throw AccountError.message(failure(data, code)) }
        let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        return (obj?["email_verification_required"] as? Bool ?? false) ? .verifyEmail : .ready
    }

    /// Signs in, then asks for the account's own patient record, which Promop makes on the
    /// first request if the account has none (an account made on another site, say).
    static func signIn(base: String, email: String, password: String) async throws {
        let (data, code) = try await send(base, "/api/v1/auth/login/", body: [
            "username": email, "password": password, "own_app": true,
        ])
        guard code == 200 else {
            throw AccountError.message(code == 401 ? "Email or password is not right." : failure(data, code))
        }
        try await ensurePatientRecord(base)
    }

    private static func ensurePatientRecord(_ base: String) async throws {
        let (data, code) = try await send(base, "/api/v1/user/", method: "GET")
        guard code == 200 else { throw AccountError.message(failure(data, code)) }
        let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        let user = obj?["user"] as? [String: Any]
        // Staff accounts have no `person_id`, but may have their own patient record.
        guard user?["own_patient_person_id"] is NSNumber || user?["person_id"] is NSNumber else {
            throw AccountError.message("This account is for clinical staff and has no patient record to attach a phone to.")
        }
    }

    /// Asks Promop to email a reset link. It answers the same whether or not the address has an
    /// account, so the app can only say a link was sent if there is one.
    static func requestPasswordReset(base: String, email: String) async throws {
        let (data, code) = try await send(base, "/api/v1/auth/request-reset/", body: ["email": email])
        guard code == 200 else { throw AccountError.message(failure(data, code)) }
    }

    /// A one-time code for the signed-in member's own record (what the web Wearables tab shows).
    static func makeCode(base: String) async throws -> String {
        let (data, code) = try await send(base, "/api/v1/open-wearables/invitation-code/",
                                          body: ["time_zone": TimeZone.current.identifier])
        guard code == 201,
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let c = obj["code"] as? String else {
            throw AccountError.message(code == 401 || code == 403
                ? "Sign in again to connect this phone." : failure(data, code))
        }
        return c
    }

    static func signOut(base: String) async {
        _ = try? await send(base, "/api/v1/auth/logout/", body: [:])
        PullLog.shared.clear()
        if let url = URL(string: base) {
            for c in HTTPCookieStorage.shared.cookies(for: url) ?? [] { HTTPCookieStorage.shared.deleteCookie(c) }
        }
    }

    /// Permanently deletes the signed-in patient's account and all its data on the server
    /// (App Store guideline 5.1.1(v)). Throws with the server's words if it refuses.
    static func deleteAccount(base: String) async throws {
        let (data, code) = try await send(base, "/api/patient-info/me/", method: "DELETE", body: ["confirm": "DELETE"])
        guard (200..<300).contains(code) else {
            throw AccountError.message(code == 401 || code == 403
                ? "Sign in again, then delete your account." : failure(data, code))
        }
        PullLog.shared.clear()
    }

    /// The note Claude wrote for each Wearables section, keyed as the server keys sections
    /// (`activity`, `sleep`, `body`, `cardiovascular`, `gait-mobility`). Empty when the server has
    /// the feature off. Needs the signed-in session, not the SDK's tokens.
    static func sectionNotes(base: String) async throws -> [String: SectionNote] {
        let (userData, userCode) = try await send(base, "/api/v1/user/", method: "GET")
        guard userCode == 200,
              let obj = try? JSONSerialization.jsonObject(with: userData) as? [String: Any],
              let user = obj["user"] as? [String: Any],
              let id = (user["own_patient_person_id"] as? NSNumber) ?? (user["person_id"] as? NSNumber)
        else { return [:] }
        let (data, code) = try await send(base, "/api/v1/patient-records/\(id)/wearable-summaries/", method: "GET")
        guard code == 200 else { return [:] }
        return parseNotes(data)
    }

    /// The notes in a `wearable-summaries` answer, whichever credential asked for it; empty when the
    /// server says they are not available.
    static func parseNotes(_ data: Data) -> [String: SectionNote] {
        guard let j = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              j["available"] as? Bool == true, let sections = j["sections"] as? [String: Any] else { return [:] }
        return sections.reduce(into: [:]) { out, pair in
            guard let s = pair.value as? [String: Any] else { return }
            out[pair.key] = SectionNote(summary: s["summary"] as? String ?? "",
                                        recommendations: s["recommendations"] as? [String] ?? [])
        }
    }

    // MARK: Plumbing

    static func send(_ base: String, _ path: String, method: String? = nil,
                             body: [String: Any]? = nil, timeout: TimeInterval = 30) async throws -> (Data, Int) {
        guard let url = URL(string: base + path) else { throw AccountError.message("That address is not valid.") }
        var req = URLRequest(url: url)
        req.timeoutInterval = timeout
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            req.httpMethod = method ?? "POST"
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            return (data, (resp as? HTTPURLResponse)?.statusCode ?? 0)
        } catch {
            throw AccountError.message("Could not reach \(url.host ?? base): \(error.localizedDescription)")
        }
    }

    /// The server's own words when it gave any (`error`, or field `errors`), else the status.
    static func failure(_ data: Data, _ code: Int) -> String {
        if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            if let errors = obj["errors"] as? [String: Any] {
                let lines = errors.values.flatMap { ($0 as? [String]) ?? [] }
                if !lines.isEmpty { return lines.joined(separator: " ") }
            }
            if let e = obj["error"] as? String { return e }
            if let d = obj["detail"] as? String { return d }
        }
        return code == 429 ? "Too many tries. Wait a few minutes and try again." : "Promop answered \(code)."
    }
}

struct SectionNote: Equatable { let summary: String; let recommendations: [String] }
