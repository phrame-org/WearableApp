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

/// One recorded activity from one device, as `sdk/users/<id>/workouts/` returns it.
struct Workout: Decodable, Identifiable {
    let id: String
    let source: String
    let sourceLabel: String
    let activityType: String
    let activityLabel: String
    let title: String?
    let start: Date
    let end: Date
    let durationMinutes: Double
    let distanceKm: Double?
    let activeEnergyKcal: Double?
    let avgHeartRate: Double?
    let maxHeartRate: Double?
    /// Every device that recorded it, the longest recording first; absent from an older server.
    let sources: Devices?

    struct Device: Hashable {
        let source: String
        let sourceLabel: String
    }

    /// The `sources` list, read leniently: an entry that is not `{source, source_label}` (or a `sources` that is
    /// not a list) is left out and never costs the workout itself.
    struct Devices: Decodable {
        let list: [Device]
        init(from decoder: Decoder) throws {
            struct Entry: Decodable {
                let device: Device?
                init(from decoder: Decoder) throws {
                    let c = try? decoder.container(keyedBy: Keys.self)
                    let key = (try? c?.decode(String.self, forKey: .source)) ?? ""
                    let label = (try? c?.decode(String.self, forKey: .sourceLabel)) ?? ""
                    device = key.isEmpty ? nil : Device(source: key, sourceLabel: label.isEmpty ? key : label)
                }
                enum Keys: String, CodingKey { case source, sourceLabel }
            }
            let entries = (try? decoder.singleValueContainer().decode([Entry].self)) ?? []
            list = entries.compactMap(\.device)
        }
    }

    /// The devices to name and filter by: `sources` (one entry per device), else the one `source`.
    var devices: [Device] {
        var seen = Set<String>()
        let own = (sources?.list ?? []).filter { seen.insert($0.source).inserted }
        return own.isEmpty ? [Device(source: source, sourceLabel: sourceLabel)] : own
    }

    /// "Garmin + Apple Health".
    var deviceLabels: String { devices.map(\.sourceLabel).joined(separator: " + ") }

    /// Decodes the answer's `workouts` list, reading ISO-8601 times with or without fractional seconds.
    static func decodeList(_ data: Data) throws -> [Workout] {
        // One item that cannot be read is skipped, not the whole list (as the Android app does).
        struct Lenient: Decodable {
            let item: Workout?
            init(from decoder: Decoder) throws { item = try? Workout(from: decoder) }
        }
        struct Body: Decodable { let workouts: [Lenient] }
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        decoder.dateDecodingStrategy = .custom { d in
            let raw = try d.singleValueContainer().decode(String.self)
            if let date = ISO8601DateFormatter().date(from: raw) ?? ISO8601DateFormatter.fractionalSeconds.date(from: raw) { return date }
            throw DecodingError.dataCorrupted(.init(codingPath: d.codingPath, debugDescription: "Bad date \(raw)"))
        }
        return try decoder.decode(Body.self, from: data).workouts.compactMap(\.item)
    }
}

extension ISO8601DateFormatter {
    static let fractionalSeconds: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter(); f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]; return f
    }()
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
        let (data, code) = try await authorizedGet(host: host, path: "wearable-summary/")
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

    /// The recorded activities of the last 90 days, newest first. A server without the route (404)
    /// has none, which is an empty list and not an error.
    static func workouts(host: String) async throws -> [Workout] {
        let (data, code) = try await authorizedGet(host: host, path: "workouts/")
        switch code {
        case 200: return try Workout.decodeList(data)
        case 404: return []
        case 401: throw PromopAPIError.notSignedIn
        case 403: throw PromopAPIError.off
        default: throw PromopAPIError.status(code)
        }
    }

    /// The note Claude wrote for each Wearables section, read with the phone's own token, which the
    /// SDK keeps fresh, so the notes do not stop when a web session lapses. Nil when this server
    /// cannot answer that way (an older deployment) or it failed: ask with the web session instead.
    static func sectionNotes(host: String) async -> [String: SectionNote]? {
        guard let (data, code) = try? await authorizedGet(host: host, path: "wearable-summaries/"), code == 200 else { return nil }
        return AccountAPI.parseNotes(data)
    }

    /// `GET {host}/api/v1/sdk/users/<user>/<path>` with the phone's token, refreshed once on a 401
    /// and retried once on a 5xx (Cloudflare's 520 in front of Promop is usually a blip).
    private static func authorizedGet(host: String, path: String) async throws -> (Data, Int) {
        let sdk = OpenWearablesHealthSDK.shared
        let base = host.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let creds = sdk.getStoredCredentials()
        guard let userId = creds["userId"] as? String, !userId.isEmpty,
              var token = creds["accessToken"] as? String,
              let url = URL(string: "\(base)/api/v1/sdk/users/\(userId)/\(path)") else {
            throw PromopAPIError.notSignedIn
        }
        var (data, code) = try await get(url, token)
        if code == 401, let refresh = creds["refreshToken"] as? String {
            token = try await refreshed(base: base, refresh: refresh, sdk: sdk)
            (data, code) = try await get(url, token)
        }
        if (500...599).contains(code) {
            try await Task.sleep(nanoseconds: 1_500_000_000)
            (data, code) = try await get(url, token)
        }
        return (data, code)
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
