import Foundation
import OpenWearablesHealthSDK

/// What Promop's `wearable-summary` endpoint returns: every 30-day aggregate on the web
/// Wearables tab (all devices that feed the record: Apple, Garmin, Oura) and the daily values
/// behind each one.
struct Summary: Decodable {
    let lastSyncAt: String?
    let coverageRatio: Double?
    let metrics: [SummaryMetric]
}

struct SummaryMetric: Decodable, Identifiable {
    var id: String { field }
    let field: String
    let label: String
    let statistic: String
    let aggregate: String
    let value: MetricValue?
    let window: Window?
    let days: [SummaryDay]
    let sources: [SummarySource]
    /// The standard code the metric is stored under, when the server sends one (older servers do not).
    let standardCode: StandardCode?

    struct Window: Decodable { let start: String; let end: String }
}

struct StandardCode: Decodable {
    let system: String?
    let code: String?
}

struct SummaryDay: Decodable, Identifiable {
    var id: String { date }
    let date: String
    let value: Double
    let inWindow: Bool
    let counted: Bool
    let status: String

    var day: Date? { SummaryDay.parser.date(from: date) }
    static let parser: DateFormatter = {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()
}

struct SummarySource: Decodable, Identifiable {
    var id: String { source }
    let source: String
    let label: String
    let value: MetricValue?
    let days: [SummaryDay]
}

/// An aggregate is a number, or text for the activity trend.
enum MetricValue: Decodable {
    case number(Double)
    case text(String)

    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if let n = try? c.decode(Double.self) { self = .number(n) }
        else { self = .text(try c.decode(String.self)) }
    }

    var number: Double? { if case .number(let n) = self { return n } else { return nil } }

    func text(digits: Int) -> String {
        switch self {
        case .number(let n): return n.formatted(.number.precision(.fractionLength(digits)))
        case .text(let s):
            return s == "insufficient_data" ? "Not enough data" : s.replacingOccurrences(of: "_", with: " ").capitalized
        }
    }
}

enum PromopAPIError: LocalizedError {
    case notSignedIn, status(Int), off
    var errorDescription: String? {
        switch self {
        case .notSignedIn: return "Not signed in to Promop. Disconnect and connect again with a new code."
        case .off: return "Promop has switched this record off."
        case .status(let code): return "Promop answered \(code)."
        }
    }
}

/// Reads the summary with the same token the SDK syncs with. The SDK keeps its tokens in the
/// Keychain and refreshes them itself while it syncs; if ours has expired we refresh once
/// here, with the same route, and hand the new token back to the SDK.
enum PromopAPI {
    static func summary(host: String) async throws -> Summary {
        let sdk = OpenWearablesHealthSDK.shared
        let base = host.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let creds = sdk.getStoredCredentials()
        guard let userId = creds["userId"] as? String, !userId.isEmpty,
              var token = creds["accessToken"] as? String,
              let url = URL(string: "\(base)/api/v1/sdk/users/\(userId)/wearable-summary/") else {
            throw PromopAPIError.notSignedIn
        }
        var (data, code) = try await get(url, token)
        if code == 401, let refresh = creds["refreshToken"] as? String {
            token = try await refreshed(base: base, refresh: refresh, sdk: sdk)
            (data, code) = try await get(url, token)
        }
        // A 5xx (Cloudflare's 520 in front of Promop is usually a blip) is tried once more.
        if (500...599).contains(code) {
            try await Task.sleep(nanoseconds: 1_500_000_000)
            (data, code) = try await get(url, token)
        }
        switch code {
        case 200: break
        case 401: throw PromopAPIError.notSignedIn
        case 403: throw PromopAPIError.off
        default: throw PromopAPIError.status(code)
        }
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return try decoder.decode(Summary.self, from: data)
    }

    private static func get(_ url: URL, _ token: String) async throws -> (Data, Int) {
        var req = URLRequest(url: url)
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.timeoutInterval = 60
        let (data, resp) = try await URLSession.shared.data(for: req)
        return (data, (resp as? HTTPURLResponse)?.statusCode ?? 0)
    }

    static func refreshed(base: String, refresh: String, sdk: OpenWearablesHealthSDK) async throws -> String {
        guard let url = URL(string: "\(base)/api/v1/token/refresh") else { throw PromopAPIError.notSignedIn }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["refresh_token": refresh])
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard (resp as? HTTPURLResponse)?.statusCode == 200,
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let token = obj["access_token"] as? String else { throw PromopAPIError.notSignedIn }
        sdk.updateTokens(accessToken: token, refreshToken: refresh)
        return token
    }
}
