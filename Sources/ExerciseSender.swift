import HealthKit
import OpenWearablesHealthSDK

/// Sends Apple Exercise Time to Promop directly.
///
/// The Open Wearables SDK has no exercise-time type, so an iPhone's active minutes never reach
/// Promop through it, while Garmin's intensity minutes feed the same field. This reads the
/// samples from HealthKit itself and posts them in the SDK's own record shape to the route the
/// SDK posts to, with the SDK's own token. Promop already reads `AppleExerciseTime` as active
/// minutes, so nothing else changes on the server.
///
/// New samples only: an anchored query keeps its place, and the anchor is saved after Promop
/// accepted every batch, so a failed send is retried whole. A repeat is harmless (Promop
/// recognises a record by its id).
enum ExerciseSender {
    private static let anchorKey = "promop.exercise.anchor"
    private static let typeId = HKQuantityTypeIdentifier.appleExerciseTime
    private static let batchSize = 500
    private static let firstDays = 30

    enum Failure: LocalizedError {
        case unavailable, notSignedIn, status(Int)
        var errorDescription: String? {
            switch self {
            case .unavailable: return "Exercise time is not available on this device."
            case .notSignedIn: return "Not signed in to Promop."
            case .status(let code): return "Promop answered \(code)."
            }
        }
    }

    /// Reads what is new since the last send and posts it. Returns how many records were sent.
    @discardableResult
    static func send(host: String) async throws -> Int {
        guard HKHealthStore.isHealthDataAvailable(),
              let type = HKObjectType.quantityType(forIdentifier: typeId) else { throw Failure.unavailable }
        let store = HKHealthStore()
        try await store.requestAuthorization(toShare: [], read: [type])

        let anchor = savedAnchor()
        let first = anchor == nil
            ? HKQuery.predicateForSamples(
                withStart: Calendar.current.date(byAdding: .day, value: -firstDays, to: Date()),
                end: nil)
            : nil
        let (samples, newAnchor) = try await read(store, type, anchor: anchor, predicate: first)
        guard !samples.isEmpty else { save(newAnchor); return 0 }

        let formatter = ISO8601DateFormatter()
        let records = samples.map { record($0, formatter) }
        for start in stride(from: 0, to: records.count, by: batchSize) {
            try await post(Array(records[start..<min(start + batchSize, records.count)]),
                           host: host, formatter: formatter)
        }
        save(newAnchor)
        return records.count
    }

    // MARK: HealthKit

    private static func read(_ store: HKHealthStore, _ type: HKQuantityType, anchor: HKQueryAnchor?,
                             predicate: NSPredicate?) async throws -> ([HKQuantitySample], HKQueryAnchor?) {
        try await withCheckedThrowingContinuation { cont in
            let query = HKAnchoredObjectQuery(type: type, predicate: predicate, anchor: anchor,
                                              limit: HKObjectQueryNoLimit) { _, added, _, newAnchor, error in
                if let error { cont.resume(throwing: error); return }
                cont.resume(returning: ((added as? [HKQuantitySample]) ?? [], newAnchor))
            }
            store.execute(query)
        }
    }

    /// One sample in the record shape the SDK sends (and Promop's reader expects).
    private static func record(_ s: HKQuantitySample, _ formatter: ISO8601DateFormatter) -> [String: Any] {
        [
            "id": s.uuid.uuidString,
            "type": HKQuantityTypeIdentifier.appleExerciseTime.rawValue,
            "startDate": formatter.string(from: s.startDate),
            "endDate": formatter.string(from: s.endDate),
            "zoneOffset": zoneOffset(at: s.startDate),
            "value": s.quantity.doubleValue(for: .minute()),
            "unit": "min",
        ]
    }

    private static func zoneOffset(at date: Date) -> String {
        let seconds = TimeZone.current.secondsFromGMT(for: date)
        let sign = seconds < 0 ? "-" : "+"
        let minutes = abs(seconds) / 60
        return String(format: "%@%02d:%02d", sign, minutes / 60, minutes % 60)
    }

    private static func savedAnchor() -> HKQueryAnchor? {
        guard let data = UserDefaults.standard.data(forKey: anchorKey) else { return nil }
        return try? NSKeyedUnarchiver.unarchivedObject(ofClass: HKQueryAnchor.self, from: data)
    }

    private static func save(_ anchor: HKQueryAnchor?) {
        guard let anchor,
              let data = try? NSKeyedArchiver.archivedData(withRootObject: anchor, requiringSecureCoding: true)
        else { return }
        UserDefaults.standard.set(data, forKey: anchorKey)
    }

    /// Forget the place, so the next send starts from the last 30 days again (on disconnect).
    static func reset() { UserDefaults.standard.removeObject(forKey: anchorKey) }

    // MARK: Promop

    private static func post(_ records: [[String: Any]], host: String,
                             formatter: ISO8601DateFormatter) async throws {
        let sdk = OpenWearablesHealthSDK.shared
        let base = host.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let creds = sdk.getStoredCredentials()
        guard let userId = creds["userId"] as? String, !userId.isEmpty,
              var token = creds["accessToken"] as? String,
              let url = URL(string: "\(base)/api/v1/sdk/users/\(userId)/sync") else { throw Failure.notSignedIn }
        let body = try JSONSerialization.data(withJSONObject: [
            "provider": "apple",
            "syncTimestamp": formatter.string(from: Date()),
            "data": ["workouts": [], "records": records, "sleep": []],
        ] as [String: Any])

        var code = try await postBody(body, to: url, token: token)
        if code == 401, let refresh = creds["refreshToken"] as? String {
            token = try await PromopAPI.refreshed(base: base, refresh: refresh, sdk: sdk)
            code = try await postBody(body, to: url, token: token)
        }
        switch code {
        case 200, 202: return
        case 401: throw Failure.notSignedIn
        default: throw Failure.status(code)
        }
    }

    private static func postBody(_ body: Data, to url: URL, token: String) async throws -> Int {
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = body
        req.timeoutInterval = 60
        let (_, resp) = try await URLSession.shared.data(for: req)
        return (resp as? HTTPURLResponse)?.statusCode ?? 0
    }
}
