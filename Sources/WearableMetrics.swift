import Foundation
import HealthKit

/// The 30-day values the Promop Wearables tab shows, computed on this phone from Apple Health.
/// Same metrics, labels and groups as the web tab. Reads only; nothing is sent anywhere.
struct MetricTile: Identifiable {
    let id: String
    let label: String
    let unit: String
    let value: String?      // nil = no data
    let note: String?       // why there is none, when we know
}

struct MetricGroup: Identifiable {
    let id: String
    let title: String
    var tiles: [MetricTile]
}

@MainActor
final class WearableMetrics: ObservableObject {
    @Published var groups: [MetricGroup] = []
    @Published var loading = false
    @Published var updated: Date?
    @Published var unavailable = false

    private let store = HKHealthStore()
    private let days = 30

    // MARK: - Units
    private let count = HKUnit.count()
    private let perMin = HKUnit.count().unitDivided(by: .minute())
    private let ms = HKUnit.secondUnit(with: .milli)
    private let km = HKUnit.meterUnit(with: .kilo)

    private func qt(_ id: HKQuantityTypeIdentifier) -> HKQuantityType { HKQuantityType(id) }

    private var readTypes: Set<HKObjectType> {
        let ids: [HKQuantityTypeIdentifier] = [
            .stepCount, .appleExerciseTime, .restingHeartRate, .heartRateVariabilitySDNN, .oxygenSaturation,
            .respiratoryRate, .vo2Max, .distanceWalkingRunning, .flightsClimbed, .heartRate,
            .bodyMassIndex, .bodyFatPercentage, .bloodPressureSystolic, .bloodPressureDiastolic,
            .walkingSpeed, .walkingStepLength, .walkingDoubleSupportPercentage, .walkingHeartRateAverage,
            .activeEnergyBurned, .basalEnergyBurned, .bodyMass,
        ]
        var set = Set<HKObjectType>(ids.map { qt($0) })
        set.insert(HKCategoryType(.sleepAnalysis))
        set.insert(HKObjectType.workoutType())
        return set
    }

    func load() async {
        guard HKHealthStore.isHealthDataAvailable() else { unavailable = true; return }
        loading = true; defer { loading = false }
        _ = try? await store.requestAuthorization(toShare: [], read: readTypes)

        let start = Calendar.current.startOfDay(
            for: Calendar.current.date(byAdding: .day, value: -days, to: Date())!)

        // Activity
        let steps = await daily(.stepCount, .cumulativeSum, count, start) { $0.sumQuantity() }
        // Cardiovascular
        let rhr = await overall(.restingHeartRate, .discreteAverage, perMin, start) { $0.averageQuantity() }
        let sdnn = await overall(.heartRateVariabilitySDNN, .discreteAverage, ms, start) { $0.averageQuantity() }
        // Respiratory
        let spo2Min = await overall(.oxygenSaturation, .discreteMin, .percent(), start) { $0.minimumQuantity() }
        let spo2Avg = await overall(.oxygenSaturation, .discreteAverage, .percent(), start) { $0.averageQuantity() }
        let resp = await overall(.respiratoryRate, .discreteAverage, perMin, start) { $0.averageQuantity() }
        // Fitness
        let vo2 = await overall(.vo2Max, .discreteAverage, HKUnit(from: "ml/(kg*min)"), start) { $0.averageQuantity() }
        let dist = await daily(.distanceWalkingRunning, .cumulativeSum, km, start) { $0.sumQuantity() }
        let flights = await daily(.flightsClimbed, .cumulativeSum, count, start) { $0.sumQuantity() }
        // Heart rate, per day
        let hrMean = await daily(.heartRate, .discreteAverage, perMin, start) { $0.averageQuantity() }
        let hrMax = await daily(.heartRate, .discreteMax, perMin, start) { $0.maximumQuantity() }
        let hrMin = await daily(.heartRate, .discreteMin, perMin, start) { $0.minimumQuantity() }
        // Body
        let bmi = await overall(.bodyMassIndex, .discreteAverage, count, start) { $0.averageQuantity() }
        let fat = await overall(.bodyFatPercentage, .discreteAverage, .percent(), start) { $0.averageQuantity() }
        let sys = await overall(.bloodPressureSystolic, .discreteAverage, .millimeterOfMercury(), start) { $0.averageQuantity() }
        let dia = await overall(.bloodPressureDiastolic, .discreteAverage, .millimeterOfMercury(), start) { $0.averageQuantity() }
        let mass = await overall(.bodyMass, .discreteAverage, .gramUnit(with: .kilo), start) { $0.averageQuantity() }
        let workout = await workoutMinutes(start)
        // Gait
        let speed = await overall(.walkingSpeed, .discreteAverage, HKUnit.meter().unitDivided(by: .second()), start) { $0.averageQuantity() }
        let stepLen = await overall(.walkingStepLength, .discreteAverage, .meter(), start) { $0.averageQuantity() }
        let dsp = await overall(.walkingDoubleSupportPercentage, .discreteAverage, .percent(), start) { $0.averageQuantity() }
        let walkHR = await overall(.walkingHeartRateAverage, .discreteAverage, perMin, start) { $0.averageQuantity() }
        // Energy
        let active = await daily(.activeEnergyBurned, .cumulativeSum, .kilocalorie(), start) { $0.sumQuantity() }
        let basal = await daily(.basalEnergyBurned, .cumulativeSum, .kilocalorie(), start) { $0.sumQuantity() }
        let activeByDay = await dailyByDate(.activeEnergyBurned, .cumulativeSum, .kilocalorie(), start) { $0.sumQuantity() }
        let basalByDay = await dailyByDate(.basalEnergyBurned, .cumulativeSum, .kilocalorie(), start) { $0.sumQuantity() }
        let total = Self.totalEnergyPerDay(active: activeByDay, basal: basalByDay)
        // Sleep
        let sleep = await sleepAverages(start)

        func t(_ id: String, _ label: String, _ unit: String, _ v: Double?, _ digits: Int = 1,
               note: String? = nil) -> MetricTile {
            MetricTile(id: id, label: label, unit: unit,
                       value: v.map { Self.format($0, digits) }, note: v == nil ? note : nil)
        }
        let na = "Apple Health does not record this."

        groups = [
            MetricGroup(id: "cardio", title: "Cardiovascular", tiles: [
                t("rhr", "Resting heart rate", "bpm", rhr, 0),
                t("sdnn", "HRV SDNN", "ms", sdnn),
                t("rmssd", "HRV RMSSD", "ms", nil, note: na),
                t("hrmean", "Avg daily heart rate", "bpm", Self.mean(hrMean)),
                t("hrmax", "Avg daily max heart rate", "bpm", Self.mean(hrMax)),
                t("sys", "Avg systolic BP", "mmHg", sys),
                t("dia", "Avg diastolic BP", "mmHg", dia),
                t("hrmin", "Avg daily min heart rate", "bpm", Self.mean(hrMin)),
            ]),
            MetricGroup(id: "resp", title: "Respiratory", tiles: [
                t("spo2min", "Min SpO\u{2082}", "%", spo2Min.map { $0 * 100 }),
                t("spo2avg", "Avg SpO\u{2082}", "%", spo2Avg.map { $0 * 100 }),
                t("resp", "Respiratory rate", "breaths/min", resp),
            ]),
            MetricGroup(id: "sleep", title: "Sleep", tiles: [
                t("sleep", "Avg sleep duration", "hrs", sleep.total),
                t("deep", "Avg deep sleep", "hrs", sleep.deep),
                t("light", "Avg light sleep", "hrs", sleep.light),
                t("rem", "Avg REM sleep", "hrs", sleep.rem),
                t("awake", "Avg time awake at night", "hrs", sleep.awake),
                t("inbed", "Avg time in bed", "hrs", nil, note: na),
            ]),
            MetricGroup(id: "fitness", title: "Fitness", tiles: [
                t("vo2", "VO\u{2082} max", "mL/kg/min", vo2),
                t("dist", "Distance", "km/day", Self.mean(dist), 2),
                t("flights", "Flights climbed", "per day", Self.mean(flights), 0),
            ]),
            MetricGroup(id: "body", title: "Body", tiles: [
                t("mass", "Body mass", "kg", mass),
                t("bmi", "Body mass index", "kg/m\u{00B2}", bmi),
                t("fat", "Body fat", "%", fat.map { $0 * 100 }),
                t("water", "Body water", "%", nil, note: na),
                t("muscle", "Muscle mass", "kg", nil, note: na),
                t("bone", "Bone mass", "kg", nil, note: na),
            ]),
            MetricGroup(id: "energy", title: "Energy", tiles: [
                t("active", "Active energy", "kcal/day", Self.mean(active), 0),
                t("basal", "Basal energy", "kcal/day", Self.mean(basal), 0),
                t("total", "Total energy", "kcal/day", Self.mean(total), 0),
                t("sedentary", "Sedentary time", "hrs/day", nil, note: na),
            ]),
            MetricGroup(id: "activity", title: "Activity", tiles: [
                t("steps", "Daily steps", "steps", Self.median(steps), 0),
                t("workout", "Workout minutes", "min per workout day", workout, 0),
            ]),
            MetricGroup(id: "gait", title: "Gait & mobility", tiles: [
                t("speed", "Walking speed", "km/hr", speed.map { $0 * 3.6 }, 2),
                t("steplen", "Step length", "cm", stepLen.map { $0 * 100 }),
                t("dsp", "Double support", "%", dsp.map { $0 * 100 }),
                t("walkhr", "Walking heart rate", "bpm", walkHR, 0),
            ]),
        ]
        updated = Date()
    }

    // MARK: - Queries

    /// One value per day with data, over the last 30 days.
    private func daily(_ id: HKQuantityTypeIdentifier, _ opt: HKStatisticsOptions, _ unit: HKUnit,
                       _ start: Date, _ pick: @escaping (HKStatistics) -> HKQuantity?) async -> [Double] {
        await withCheckedContinuation { cont in
            let q = HKStatisticsCollectionQuery(
                quantityType: qt(id),
                quantitySamplePredicate: HKQuery.predicateForSamples(withStart: start, end: nil),
                options: opt, anchorDate: start, intervalComponents: DateComponents(day: 1))
            q.initialResultsHandler = { _, results, _ in
                var out: [Double] = []
                results?.enumerateStatistics(from: start, to: Date()) { s, _ in
                    if let v = pick(s)?.doubleValue(for: unit) { out.append(v) }
                }
                cont.resume(returning: out)
            }
            store.execute(q)
        }
    }

    /// Like `daily`, but keyed by the day so two metrics can be paired.
    private func dailyByDate(_ id: HKQuantityTypeIdentifier, _ opt: HKStatisticsOptions, _ unit: HKUnit,
                             _ start: Date, _ pick: @escaping (HKStatistics) -> HKQuantity?) async -> [Date: Double] {
        await withCheckedContinuation { cont in
            let q = HKStatisticsCollectionQuery(
                quantityType: qt(id),
                quantitySamplePredicate: HKQuery.predicateForSamples(withStart: start, end: nil),
                options: opt, anchorDate: start, intervalComponents: DateComponents(day: 1))
            q.initialResultsHandler = { _, results, _ in
                var out: [Date: Double] = [:]
                results?.enumerateStatistics(from: start, to: Date()) { s, _ in
                    if let v = pick(s)?.doubleValue(for: unit) { out[s.startDate] = v }
                }
                cont.resume(returning: out)
            }
            store.execute(q)
        }
    }

    private func overall(_ id: HKQuantityTypeIdentifier, _ opt: HKStatisticsOptions, _ unit: HKUnit,
                         _ start: Date, _ pick: @escaping (HKStatistics) -> HKQuantity?) async -> Double? {
        await withCheckedContinuation { cont in
            let q = HKStatisticsQuery(
                quantityType: qt(id),
                quantitySamplePredicate: HKQuery.predicateForSamples(withStart: start, end: nil),
                options: opt) { _, stats, _ in
                cont.resume(returning: stats.flatMap(pick)?.doubleValue(for: unit))
            }
            store.execute(q)
        }
    }

    /// Mean workout minutes over the days that had a workout, as Promop computes it. A workout
    /// counts on the day it started.
    private func workoutMinutes(_ start: Date) async -> Double? {
        let workouts: [HKWorkout] = await withCheckedContinuation { cont in
            let q = HKSampleQuery(sampleType: HKObjectType.workoutType(),
                                  predicate: HKQuery.predicateForSamples(withStart: start, end: nil),
                                  limit: HKObjectQueryNoLimit, sortDescriptors: nil) { _, s, _ in
                cont.resume(returning: (s as? [HKWorkout]) ?? [])
            }
            store.execute(q)
        }
        var perDay: [Date: Double] = [:]
        for w in workouts { perDay[Calendar.current.startOfDay(for: w.startDate), default: 0] += w.duration / 60 }
        return Self.mean(Array(perDay.values))
    }

    private struct Sleep { var total, deep, light, rem, awake: Double? }

    /// Average hours per night, over nights that have sleep data. Each sample counts on the day it ends.
    private func sleepAverages(_ start: Date) async -> Sleep {
        let samples: [HKCategorySample] = await withCheckedContinuation { cont in
            let q = HKSampleQuery(sampleType: HKCategoryType(.sleepAnalysis),
                                  predicate: HKQuery.predicateForSamples(withStart: start, end: nil),
                                  limit: HKObjectQueryNoLimit, sortDescriptors: nil) { _, s, _ in
                cont.resume(returning: (s as? [HKCategorySample]) ?? [])
            }
            store.execute(q)
        }
        // A phone and a watch can both write the same night; keep the one source with most samples
        // so hours are not counted twice.
        let bySource = Dictionary(grouping: samples, by: { $0.sourceRevision.source.bundleIdentifier })
        let main = bySource.values.max { $0.count < $1.count } ?? []
        var perDay: [Date: [String: Double]] = [:]
        let cal = Calendar.current
        for s in main {
            let hrs = s.endDate.timeIntervalSince(s.startDate) / 3600
            let key: String
            switch HKCategoryValueSleepAnalysis(rawValue: s.value) {
            case .asleepDeep: key = "deep"
            case .asleepCore: key = "light"
            case .asleepREM: key = "rem"
            case .asleepUnspecified: key = "other"
            case .awake: key = "awake"
            default: continue   // in bed
            }
            perDay[cal.startOfDay(for: s.endDate), default: [:]][key, default: 0] += hrs
        }
        func avg(_ keys: [String]) -> Double? {
            let v = perDay.values.map { d in keys.reduce(0) { $0 + (d[$1] ?? 0) } }.filter { $0 > 0 }
            return v.isEmpty ? nil : v.reduce(0, +) / Double(v.count)
        }
        return Sleep(total: avg(["deep", "light", "rem", "other"]), deep: avg(["deep"]),
                     light: avg(["light"]), rem: avg(["rem"]), awake: avg(["awake"]))
    }

    // MARK: - Maths

    /// Total energy per day, as the Promop server derives it: active + basal for each day that has
    /// both, nothing for a day missing either. Apple Health reports no total of its own.
    nonisolated static func totalEnergyPerDay(active: [Date: Double], basal: [Date: Double]) -> [Double] {
        active.compactMap { day, a in basal[day].map { a + $0 } }
    }

    nonisolated static func mean(_ v: [Double]) -> Double? { v.isEmpty ? nil : v.reduce(0, +) / Double(v.count) }

    private static func median(_ v: [Double]) -> Double? {
        guard !v.isEmpty else { return nil }
        let s = v.sorted(), m = s.count / 2
        return s.count % 2 == 1 ? s[m] : (s[m - 1] + s[m]) / 2
    }

    private static func format(_ v: Double, _ digits: Int) -> String {
        v.formatted(.number.precision(.fractionLength(digits)))
    }
}
