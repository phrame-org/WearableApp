import HealthKit

/// Looks, on the phone, at which Apple Health types have data from the last 30 days, so we
/// know what a person's watch really writes. Reads only; nothing is sent anywhere.
@MainActor
final class Inventory: ObservableObject {
    struct Row: Identifiable {
        let id = UUID()
        let label: String
        let identifier: String
        let count: Int          // samples in the last 30 days, capped
        let latest: Date?
        let sources: [String]   // apps and devices that wrote them
    }
    @Published var rows: [Row] = []
    @Published var running = false
    static let cap = 5000

    private let store = HKHealthStore()

    func run() async {
        guard HKHealthStore.isHealthDataAvailable() else { return }
        running = true; defer { running = false }
        let types = Set(WatchTypes.inventory.map { $0.type })
        _ = try? await store.requestAuthorization(toShare: [], read: types)
        let since = Calendar.current.date(byAdding: .day, value: -30, to: Date())!
        let predicate = HKQuery.predicateForSamples(withStart: since, end: nil)
        var out: [Row] = []
        for (label, type) in WatchTypes.inventory {
            let samples = await fetch(type, predicate)
            guard !samples.isEmpty else { continue }
            let sources = Set(samples.map { $0.sourceRevision.source.name }).sorted()
            out.append(Row(label: label, identifier: type.identifier, count: samples.count,
                           latest: samples.first?.endDate, sources: sources))
        }
        rows = out
    }

    private func fetch(_ type: HKSampleType, _ predicate: NSPredicate) async -> [HKSample] {
        await withCheckedContinuation { cont in
            let sort = NSSortDescriptor(key: HKSampleSortIdentifierEndDate, ascending: false)
            let q = HKSampleQuery(sampleType: type, predicate: predicate, limit: Self.cap,
                                  sortDescriptors: [sort]) { _, samples, _ in
                cont.resume(returning: samples ?? [])
            }
            store.execute(q)
        }
    }

    /// A plain-text report to copy and send.
    var report: String {
        rows.map { r in
            let n = r.count >= Self.cap ? "\(Self.cap)+" : "\(r.count)"
            let when = r.latest.map { DateFormatter.localizedString(from: $0, dateStyle: .short, timeStyle: .short) } ?? "-"
            return "\(r.label) | \(r.identifier) | \(n) samples (30 days) | latest \(when) | from: \(r.sources.joined(separator: ", "))"
        }.joined(separator: "\n")
    }
}
