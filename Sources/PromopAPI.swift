import Foundation
import OpenWearablesHealthSDK

/// What Promop's `wearable-summary` endpoint returns: every 30-day aggregate on the web
/// Wearables tab (all devices that feed the record: Apple, Garmin, Oura) and the daily values
/// behind each one.
struct Summary: Decodable {
    let lastSyncAt: String?
    /// When data last reached the record, from any source; nil from a server that does not say.
    let lastReceivedAt: String?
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

/// One device's share of a metric: its own 30-day figure and days. The server sends one entry per device
/// that holds a row for the metric (an older server: only when two or more do, else an empty list).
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

    func text(digits: Int, signed: Bool = false) -> String {
        switch self {
        case .number(let n): return MetricValue.shown(n, digits: digits, signed: signed)
        case .text(let s):
            return s == "insufficient_data" ? "Not enough data" : s.replacingOccurrences(of: "_", with: " ").capitalized
        }
    }

    /// A number as a tile shows it. A signed one (a difference from a baseline, which is as often below zero
    /// as above) says which side it is on: "+0.30", "-0.12", and "0.00" for zero or what rounds to it.
    static func shown(_ n: Double, digits: Int, signed: Bool = false, locale: Locale = .current) -> String {
        let style = FloatingPointFormatStyle<Double>.number.precision(.fractionLength(digits)).locale(locale)
        guard signed else { return n.formatted(style) }
        let scale = pow(10, Double(digits))
        let roundsToZero = (n * scale).rounded() == 0   // never "-0.00"
        return (roundsToZero ? 0 : n).formatted(style.sign(strategy: .always(includingZero: false)))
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

/// The tips Claude wrote on the server about the recorded workouts, as `sdk/users/<id>/workout-insights/`
/// returns them: the pattern of the last 30 days, the last three days, and a few typed tips.
struct WorkoutInsights: Equatable {
    enum Kind: String, CaseIterable {
        case doMore = "do_more", easeOff = "ease_off", keepUp = "keep_up", insight

        /// The kind in words, shown beside every tip (never told by colour alone).
        var label: String {
            switch self {
            case .doMore: return "Do more"
            case .easeOff: return "Ease off"
            case .keepUp: return "Keep up"
            case .insight: return "Insight"
            }
        }
    }

    struct Tip: Equatable { let kind: Kind; let text: String }

    /// About the last 30 days.
    let summary: String
    /// About the last three days; empty when the server had nothing to say.
    let recent: String
    let tips: [Tip]

    /// The server writes at most four tips; no more than that are ever shown.
    static let maxTips = 4
}

/// One answer of the `workout-insights` route. `pending` means the note is still being written.
struct WorkoutInsightsAnswer: Equatable {
    let pending: Bool
    let insights: WorkoutInsights?

    /// Read leniently: a field that is missing or of the wrong type is left out and never an error, a tip with
    /// an unknown kind or no text is skipped, and a deployment with no AI key (`available` false) has nothing.
    static func parse(_ data: Data) -> WorkoutInsightsAnswer {
        guard let j = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              j["available"] as? Bool == true else { return WorkoutInsightsAnswer(pending: false, insights: nil) }
        let pending = j["pending"] as? Bool == true
        guard let raw = j["insights"] as? [String: Any] else { return WorkoutInsightsAnswer(pending: pending, insights: nil) }
        func text(_ value: Any?) -> String { (value as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        let tips: [WorkoutInsights.Tip] = (raw["tips"] as? [Any] ?? []).compactMap { item in
            guard let t = item as? [String: Any], let kind = WorkoutInsights.Kind(rawValue: text(t["kind"])) else { return nil }
            let words = text(t["text"])
            return words.isEmpty ? nil : WorkoutInsights.Tip(kind: kind, text: words)
        }.prefix(WorkoutInsights.maxTips).map { $0 }
        let insights = WorkoutInsights(summary: text(raw["summary"]), recent: text(raw["recent"]), tips: tips)
        let empty = insights.summary.isEmpty && insights.recent.isEmpty && tips.isEmpty
        return WorkoutInsightsAnswer(pending: pending, insights: empty ? nil : insights)
    }

    /// What the panel shows after this answer: the tips it carries; with none, what is on screen stays only
    /// while the note is still being written, and otherwise there is no panel.
    func shown(over current: WorkoutInsights?) -> WorkoutInsights? { insights ?? (pending ? current : nil) }
}

/// Asks for the workout tips and, while the server is still writing them, asks again: after 6 seconds, at
/// most three more times. Still pending after that, whatever is on screen stays and the asking stops.
enum WorkoutInsightsLoader {
    static let retries = 3
    static let retryDelay: UInt64 = 6_000_000_000

    /// - hasWorkouts: the tips are asked for only when the list has a workout; with none there is no panel.
    /// - current: the tips on screen now.
    /// - account: the record signed in right now. An answer that comes back after it changed belongs to
    ///   another account: it is dropped and there is no panel.
    /// - fetch: one request; nil when it failed (an older server's 404, 401/403, no network), which means no panel.
    /// - pause: waits the given nanoseconds between two tries.
    /// - show: called with what the panel should show now (nil: no panel).
    @MainActor
    static func run(hasWorkouts: Bool, current: WorkoutInsights?,
                    account: () -> String?,
                    fetch: () async -> WorkoutInsightsAnswer?,
                    pause: (UInt64) async -> Void = { try? await Task.sleep(nanoseconds: $0) },
                    show: (WorkoutInsights?) -> Void) async {
        guard hasWorkouts else { show(nil); return }
        let who = account()
        var current = current
        for attempt in 0...retries {
            let answer = await fetch()
            if Task.isCancelled { return }   // a newer load, or the screen went away: leave it as it is
            guard account() == who, let answer else { show(nil); return }
            current = answer.shown(over: current)
            show(current)
            guard answer.pending, attempt < retries else { return }
            await pause(retryDelay)
            if Task.isCancelled { return }
        }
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

    /// The tips about the workouts, read with the phone's own token. Nil when there is no answer to show: an
    /// older server without the route or a record with sync off (404), 401/403, or any failure. The phone-token
    /// route alone: the web-session route arrived in the same server release, and the tips are only asked for
    /// after the workouts were read with this same token, so there is nothing for a fallback to rescue.
    static func workoutInsights(host: String, timeZone: TimeZone = .current) async -> WorkoutInsightsAnswer? {
        guard let (data, code) = try? await authorizedGet(host: host, path: workoutInsightsPath(zone: timeZone.identifier)),
              code == 200 else { return nil }
        return WorkoutInsightsAnswer.parse(data)
    }

    /// `workout-insights/?tz=<IANA zone>`: the reader's zone, so "today" in the tips is theirs.
    static func workoutInsightsPath(zone: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~/")   // not "+": a query would read `Etc/GMT+5` as a space
        guard !zone.isEmpty, let tz = zone.addingPercentEncoding(withAllowedCharacters: allowed) else { return "workout-insights/" }
        return "workout-insights/?tz=\(tz)"
    }

    /// Whether the member lets Promop send figures to Anthropic for the summaries and tips.
    static func aiConsent(host: String) async -> AIConsentRead {
        guard let (data, code) = try? await authorized(host: host, path: "ai-consent/") else { return .failed }
        return AIConsentRead.from(data, code)
    }

    /// Saves that choice and returns it as Promop now has it.
    static func setAIConsent(host: String, granted: Bool) async throws -> AIConsent {
        let body = try JSONSerialization.data(withJSONObject: ["granted": granted])
        let (data, code) = try await authorized(host: host, path: "ai-consent/", body: body)
        guard case .answered(let consent) = AIConsentRead.from(data, code) else { throw PromopAPIError.status(code) }
        return consent
    }

    /// The record this phone is signed in to, to tell when an answer belongs to another account.
    static var userId: String? { OpenWearablesHealthSDK.shared.getStoredCredentials()["userId"] as? String }

    private static func authorizedGet(host: String, path: String) async throws -> (Data, Int) {
        try await authorized(host: host, path: path)
    }

    /// `GET {host}/api/v1/sdk/users/<user>/<path>` (a `POST` when there is a JSON `body`) with the phone's
    /// token, refreshed once on a 401 and retried once on a 5xx (Cloudflare's 520 in front of Promop is
    /// usually a blip).
    private static func authorized(host: String, path: String, body: Data? = nil) async throws -> (Data, Int) {
        let sdk = OpenWearablesHealthSDK.shared
        let base = host.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let creds = sdk.getStoredCredentials()
        guard let userId = creds["userId"] as? String, !userId.isEmpty,
              var token = creds["accessToken"] as? String,
              let url = URL(string: "\(base)/api/v1/sdk/users/\(userId)/\(path)") else {
            throw PromopAPIError.notSignedIn
        }
        var (data, code) = try await send(url, token, body)
        if code == 401, let refresh = creds["refreshToken"] as? String {
            token = try await refreshed(base: base, refresh: refresh, sdk: sdk)
            (data, code) = try await send(url, token, body)
        }
        if (500...599).contains(code) {
            try await Task.sleep(nanoseconds: 1_500_000_000)
            (data, code) = try await send(url, token, body)
        }
        return (data, code)
    }

    private static func send(_ url: URL, _ token: String, _ body: Data?) async throws -> (Data, Int) {
        var req = URLRequest(url: url)
        if let body {
            req.httpMethod = "POST"
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = body
        }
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
