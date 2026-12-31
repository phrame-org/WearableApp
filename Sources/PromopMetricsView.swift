import SwiftUI
import Charts

/// Display details for each aggregate, grouped as on the web Wearables tab.
/// `signed` marks a difference from a baseline: its values go below zero, are shown with their sign, and its
/// chart keeps zero in view.
struct Spec { let field: String; let label: String; let unit: String; let digits: Int; var signed = false }
private struct Group { let key: String; let title: String; let specs: [Spec] }

private let groups: [Group] = [
    Group(key: "activity", title: "Activity", specs: [
        Spec(field: "median_daily_steps_30d", label: "Daily steps", unit: "steps", digits: 0),
        Spec(field: "workout_minutes_per_day_30d", label: "Workout minutes", unit: "min per workout day", digits: 0),
        Spec(field: "distance_km_per_day_30d", label: "Distance", unit: "km/day", digits: 2),
        Spec(field: "flights_climbed_per_day_30d", label: "Flights climbed", unit: "per day", digits: 0),
        Spec(field: "active_energy_per_day_30d", label: "Active energy", unit: "kcal/day", digits: 0),
        Spec(field: "basal_energy_per_day_30d", label: "Basal energy", unit: "kcal/day", digits: 0),
        Spec(field: "total_energy_per_day_30d", label: "Total energy", unit: "kcal/day", digits: 0),
        Spec(field: "sedentary_hours_per_day_30d", label: "Sedentary time", unit: "hrs/day", digits: 1)]),
    Group(key: "workouts", title: "Workouts", specs: []),
    Group(key: "sleep", title: "Sleep", specs: [
        Spec(field: "sleep_duration_hours_avg_30d", label: "Avg sleep duration", unit: "hrs", digits: 1),
        Spec(field: "deep_sleep_hours_avg_30d", label: "Avg deep sleep", unit: "hrs", digits: 1),
        Spec(field: "light_sleep_hours_avg_30d", label: "Avg light sleep", unit: "hrs", digits: 1),
        Spec(field: "rem_sleep_hours_avg_30d", label: "Avg REM sleep", unit: "hrs", digits: 1),
        Spec(field: "awake_hours_avg_30d", label: "Avg time awake at night", unit: "hrs", digits: 1),
        Spec(field: "time_in_bed_hours_avg_30d", label: "Avg time in bed", unit: "hrs", digits: 1),
        Spec(field: "sleep_efficiency_pct_avg_30d", label: "Avg sleep efficiency", unit: "%", digits: 1)]),
    Group(key: "body", title: "Body", specs: [
        Spec(field: "body_mass_avg_30d", label: "Body mass", unit: "kg", digits: 1),
        Spec(field: "body_bmi_avg_30d", label: "Body mass index", unit: "kg/m\u{00B2}", digits: 1),
        Spec(field: "body_fat_pct_avg_30d", label: "Body fat", unit: "%", digits: 1),
        Spec(field: "body_water_pct_avg_30d", label: "Body water", unit: "%", digits: 1),
        Spec(field: "muscle_mass_kg_avg_30d", label: "Muscle mass", unit: "kg", digits: 1),
        Spec(field: "bone_mass_kg_avg_30d", label: "Bone mass", unit: "kg", digits: 1),
        // The night's skin temperature against the wearer's own baseline (Oura, Garmin, WHOOP).
        Spec(field: "skin_temp_deviation_avg_30d", label: "Skin Temp. vs Baseline", unit: "\u{00B0}C", digits: 2, signed: true)]),
    Group(key: "cardiovascular", title: "Heart", specs: [
        Spec(field: "resting_heart_rate_avg_30d", label: "Resting heart rate", unit: "bpm", digits: 0),
        Spec(field: "heart_rate_max_avg_30d", label: "Avg daily max heart rate", unit: "bpm", digits: 1),
        Spec(field: "heart_rate_min_avg_30d", label: "Avg daily min heart rate", unit: "bpm", digits: 1),
        Spec(field: "heart_rate_mean_avg_30d", label: "Avg daily heart rate", unit: "bpm", digits: 1),
        Spec(field: "systolic_bp_avg_30d", label: "Avg systolic BP", unit: "mmHg", digits: 1),
        Spec(field: "diastolic_bp_avg_30d", label: "Avg diastolic BP", unit: "mmHg", digits: 1),
        Spec(field: "hrv_rmssd_avg_30d", label: "HRV RMSSD", unit: "ms", digits: 1),
        Spec(field: "hrv_sdnn_avg_30d", label: "HRV SDNN", unit: "ms", digits: 1),
        Spec(field: "oxygen_saturation_min_30d", label: "Min SpO\u{2082}", unit: "%", digits: 1),
        Spec(field: "oxygen_saturation_avg_30d", label: "Avg SpO\u{2082}", unit: "%", digits: 1),
        Spec(field: "respiratory_rate_avg_30d", label: "Respiratory rate", unit: "breaths/min", digits: 1),
        Spec(field: "vo2_max_avg_30d", label: "VO\u{2082} max", unit: "mL/kg/min", digits: 1)]),
    Group(key: "gait-mobility", title: "Gait", specs: [
        Spec(field: "walking_speed_avg_30d", label: "Walking speed", unit: "km/hr", digits: 2),
        Spec(field: "walking_step_length_avg_30d", label: "Step length", unit: "cm", digits: 1),
        Spec(field: "walking_double_support_pct_avg_30d", label: "Double support", unit: "%", digits: 1),
        Spec(field: "walking_hr_avg_30d", label: "Walking heart rate", unit: "bpm", digits: 0)]),
]

/// One tab's tiles in the order shown (nothing for a key that is not a tab).
func tileSpecs(tab key: String) -> [Spec] { groups.first { $0.key == key }?.specs ?? [] }

/// Tiles shown only when there is a figure for them (the rest always show, empty or not).
private let hiddenWhenEmpty: Set<String> = ["hrv_sdnn_avg_30d", "total_energy_per_day_30d", "sleep_efficiency_pct_avg_30d"]

/// What a tile or sheet is opened on: one aggregate with its display details.
private struct Picked: Identifiable {
    let spec: Spec
    let metric: SummaryMetric?
    var id: String { spec.field }
}

/// The Wearables tab as the web shows it: Promop's own aggregates (every device that feeds the
/// record, Oura included) with a chart of the daily values behind each. Tap a tile for the full chart.
struct PromopMetricsView: View {
    @EnvironmentObject var model: SyncModel
    @EnvironmentObject var ai: AIConsentModel
    @State private var showAIChoice = false
    @State private var summary: Summary?
    @State private var error: String?
    @State private var loading = false
    @State private var picked: Picked?
    @State private var notes: [String: SectionNote] = [:]
    @State private var selectedKey = "activity"
    @State private var workouts: [Workout]?
    @State private var workoutDevice: String?
    @State private var workoutsError: String?
    @State private var workoutTips: WorkoutInsights?
    @State private var tipsTask: Task<Void, Never>?
    /// When a connected account was last read (a real time), and why Refresh could not read them when it could not.
    @State private var lastSync: Date?
    @State private var refreshNote: String?
    @State private var refreshTask: Task<Void, Never>?
    private let columns = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                // One tab per section, always shown (as on Android), and kept outside .refreshable:
                // on iOS 26, .refreshable wrapping SectionTabs's horizontal ScrollView blanks out its labels.
                SectionTabs(titles: shownGroups.map { ($0.key, $0.title) }, selected: $selectedKey)
                ScrollView {
                    VStack(alignment: .leading, spacing: 20) {
                        if let error { Text(error).font(.footnote).foregroundColor(.red) }
                        if summary == nil && loading {
                            ProgressView("Loading from Promop…").frame(maxWidth: .infinity).padding(.top, 60)
                        }
                        if let summary {
                            header(summary)
                            if ai.available { aiRow }
                            let byField = Dictionary(uniqueKeysWithValues: summary.metrics.map { ($0.field, $0) })
                            if currentKey == "workouts" {
                                WorkoutsSection(workouts: workouts, error: workoutsError, tips: ai.granted ? workoutTips : nil, device: $workoutDevice)
                            }
                            ForEach(shownGroups.filter { $0.key == currentKey && $0.key != "workouts" }, id: \.title) { group in
                                VStack(alignment: .leading, spacing: 8) {
                                    Text("\(group.title) (30-day)").font(.headline)
                                        .accessibilityAddTraits(.isHeader)
                                    if ai.granted, let note = notes[group.key] { NoteCard(note: note) }
                                    LazyVGrid(columns: columns, spacing: 10) {
                                        ForEach(group.specs.filter { !hiddenWhenEmpty.contains($0.field) || byField[$0.field]?.value != nil }, id: \.field) { spec in
                                            Button { picked = Picked(spec: spec, metric: byField[spec.field]) } label: {
                                                PromopTile(spec: spec, metric: byField[spec.field])
                                            }.buttonStyle(.plain)
                                        }
                                    }
                                }
                            }
                            footer(summary)
                        }
                    }
                    .padding()
                }
                .refreshable { await runRefresh() }
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Wearables")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .principal) { PhrameTitle() } }
            .accountCorner(model.accountEmail)
            .task { await runRefresh() }
            .onDisappear { tipsTask?.cancel() }
            // Tips from one account never show for another.
            .onChange(of: model.host) { clearTips(); lastSync = nil; refreshNote = nil }
            .onChange(of: model.connected) { clearTips(); lastSync = nil; refreshNote = nil }
            .onChange(of: model.hasRecord) { clearTips(); lastSync = nil; refreshNote = nil }
            // Turned off: what is shown goes at once. Turned on: it is asked for, unless a load under way will.
            .onChange(of: ai.granted) { _, granted in
                if !granted { notes = [:]; clearTips() }
                else if !loading { Task { await loadAI() } }
            }
            .sheet(isPresented: $showAIChoice) { AIConsentSheet() }
            .sheet(item: $picked) { MetricDetail(spec: $0.spec, metric: $0.metric) }
        }
    }

    /// Gait & Mobility is shown only when the patient has something in it.
    private var shownGroups: [Group] {
        let byField = Dictionary(uniqueKeysWithValues: (summary?.metrics ?? []).map { ($0.field, $0) })
        return groups.filter { group in
            group.key != "gait-mobility" || group.specs.contains { byField[$0.field]?.value != nil }
        }
    }

    /// The chosen tab, or the first one when it is not shown (Gait & Mobility emptied).
    private var currentKey: String {
        shownGroups.contains { $0.key == selectedKey } ? selectedKey : (shownGroups.first?.key ?? selectedKey)
    }

    /// The way to the AI switch from this tab, shown only when the server offers the feature.
    private var aiRow: some View {
        Button { showAIChoice = true } label: {
            HStack {
                Label("\(AIDisclosure.title): \(ai.granted ? "On" : "Off")", systemImage: "sparkles")
                Spacer()
                Image(systemName: "chevron.right")
            }
            .font(.caption).foregroundColor(.secondary)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func header(_ s: Summary) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            if let refreshNote { Text(refreshNote).font(.caption).foregroundColor(.secondary) }
            // The day the figures run to. When data last arrived, and the coverage, are at the foot of the tab.
            if let day = SyncTime.shownDay(s.lastSyncAt) {
                Text("Data through \(day)").font(.caption).foregroundColor(.secondary)
            }
        }
    }

    /// When data last arrived (a real time) and the coverage, in small print at the bottom of every tab.
    private func footer(_ s: Summary) -> some View {
        VStack(spacing: 2) {
            if let last = SyncTime.lastSync(received: s.lastReceivedAt, accounts: lastSync) {
                Text("Last sync \(SyncTime.shown(last))")
            }
            if let c = s.coverageRatio {
                Text("Coverage \((c * 100).formatted(.number.precision(.fractionLength(0))))% of the last 30 days")
            }
        }
        .font(.caption2).foregroundColor(.secondary)
        .frame(maxWidth: .infinity)
    }

    /// One refresh at a time, in a task of its own: a pull while one runs waits for that one, and neither
    /// SwiftUI ending the gesture's task (it does when the view updates) nor leaving the tab stops the reads
    /// half way, which would only have them asked for again.
    @MainActor private func runRefresh() async {
        if let running = refreshTask { await running.value; return }
        let task = Task { @MainActor in await refresh() }
        refreshTask = task
        await task.value
        refreshTask = nil
    }

    /// Pull-to-refresh, and each showing: shows what Promop has, then brings the record up to date and shows
    /// that. Promop reads Oura only every few hours and WHOOP only when asked, and Garmin sends a day when it
    /// chooses to, so re-reading the summary alone never brought today in. Each connected account is asked
    /// for now (each at most once in five minutes, so coming back to the tab costs three small reads).
    @MainActor private func refresh() async {
        await load()   // at once: an account that is slow to answer must not hold what is already there
        // The accounts are read with the web session; a phone connected with a code has none.
        guard let base = AccountAPI.normalized(model.host), model.accountEmail != nil else { return }
        let before = await AccountAPI.connections(base: base)
        refreshNote = before.signedIn ? nil
            : "Your connected devices were not read: the sign-in here has expired. Sign out and sign in again."
        guard before.signedIn else { return }   // the last time known stays on screen
        lastSync = SyncTime.latest(Array(before.status.values))
        let connected = Set(before.status.filter { $0.value.connected }.keys)
        let pulled = await AccountAPI.pull(base: base, connected: connected)
        // An account that answered was read just now, new values or not: the times moved.
        guard pulled.asked else { return }
        let after = await AccountAPI.connections(base: base)
        if after.signedIn { lastSync = SyncTime.latest(Array(after.status.values)) }
        await load()
        guard pulled.changed else { return }
        // Promop works the 30-day figures out again on a worker just after it stores new values.
        try? await Task.sleep(nanoseconds: Self.deriveWait)
        await load()
    }

    /// How long Promop is given to work the 30-day figures out again after a sync stored something.
    private static let deriveWait: UInt64 = 5_000_000_000

    private func load() async {
        loading = true; defer { loading = false }
        // A user who onboarded with Garmin, Oura or WHOOP (no Apple Health) may have an account
        // session without a record token yet: mint one now, as Android does, before reading the summary.
        if !model.hasRecord && model.accountEmail != nil {
            if let err = await model.ensureRecordToken() {
                self.error = err
                return
            }
        }
        do { summary = try await PromopAPI.summary(host: model.host); error = nil }
        catch { self.error = error.localizedDescription }
        // The workouts and the AI text are optional (an older server has neither) and independent: a failure
        // of either leaves the tiles alone. The AI choice is read while the workouts are.
        async let fetched = Self.fetchWorkouts(host: model.host)
        async let choice: Void = ai.refresh()
        switch await fetched {
        case .success(let list): workouts = list; workoutsError = nil
        case .failure(let e):
            // A refresh that was cancelled (the pull-to-refresh ended, the view went away) is not a failure.
            if e is CancellationError || (e as? URLError)?.code == .cancelled { break }
            workoutsError = e.localizedDescription; if workouts == nil { workouts = [] }
        }
        await choice
        if !Task.isCancelled { await loadAI() }
    }

    /// The section notes and workout tips, only while the member has the AI features on: otherwise
    /// neither is asked for, and none is kept.
    @MainActor private func loadAI() async {
        guard ai.granted else { notes = [:]; clearTips(); return }
        loadTips()
        // The notes: the phone's own token reads them; a server that cannot answer that way is asked with the web session.
        var fresh = await PromopAPI.sectionNotes(host: model.host)
        if fresh == nil, ai.granted, let base = AccountAPI.normalized(model.host) {
            fresh = (try? await AccountAPI.sectionNotes(base: base)) ?? [:]
        }
        if ai.granted { notes = fresh ?? [:] }   // switched off while asking: dropped
    }

    /// The workout tips, asked for when the list has a workout. They load apart from the rest, so a note the
    /// server is still writing never holds the refresh spinner: the server can hold each of the four requests
    /// for up to 12 s, with 6 s between them, so the asking can last about a minute. A failure shows nothing
    /// and leaves the list alone.
    private func loadTips() {
        tipsTask?.cancel()
        let host = model.host
        let hasWorkouts = workouts?.isEmpty == false
        tipsTask = Task { @MainActor in
            await WorkoutInsightsLoader.run(hasWorkouts: hasWorkouts, current: workoutTips,
                                            account: { PromopAPI.userId },
                                            fetch: { ai.granted ? await PromopAPI.workoutInsights(host: host) : nil },
                                            show: { workoutTips = $0 })
        }
    }

    private func clearTips() {
        tipsTask?.cancel()
        workoutTips = nil
    }

    private static func fetchWorkouts(host: String) async -> Result<[Workout], Error> {
        do { return .success(try await PromopAPI.workouts(host: host)) } catch { return .failure(error) }
    }
}

private extension View {
    /// The signed-in account's email, small, at the upper right. Nothing when no account is signed in.
    @ViewBuilder func accountCorner(_ email: String?) -> some View {
        if let email {
            let label = Text(email).font(.caption2).foregroundColor(.secondary).lineLimit(1)
            // iOS 26 draws a bubble behind a toolbar item, which would make the address look like a button.
            // The compiler check keeps older Xcode, without that SDK, building.
            #if compiler(>=6.2)
            if #available(iOS 26.0, *) {
                toolbar { ToolbarItem(placement: .topBarTrailing) { label }.sharedBackgroundVisibility(.hidden) }
            } else {
                toolbar { ToolbarItem(placement: .topBarTrailing) { label } }
            }
            #else
            toolbar { ToolbarItem(placement: .topBarTrailing) { label } }
            #endif
        } else {
            self
        }
    }
}

private struct PromopTile: View {
    let spec: Spec
    let metric: SummaryMetric?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(spec.label).font(.caption).foregroundColor(.secondary).lineLimit(2, reservesSpace: true)
            if let v = metric?.value {
                HStack(alignment: .top, spacing: 8) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(v.text(digits: spec.digits, signed: spec.signed))
                            .font(.system(.title2, design: .rounded).weight(.semibold))
                            .minimumScaleFactor(0.6).lineLimit(1)
                        Text(spec.unit.isEmpty ? " " : spec.unit).font(.caption2).foregroundColor(.secondary).lineLimit(1)
                    }
                    Spacer(minLength: 0)
                    if let day = metric?.latest, case .number = v {
                        LatestValue(day: day, digits: spec.digits, unit: spec.unit, signed: spec.signed,
                                    trend: metric?.trend() ?? .neutral, movement: metric?.movement())
                    }
                }
            } else {
                Text("\u{2014}").font(.system(.title2, design: .rounded)).foregroundColor(.secondary)
                Text("No data").font(.caption2).foregroundColor(.secondary)
            }
            let split = metric?.tileSources ?? []
            if split.count > 1 {
                // One number and one line per device, each in its own colour.
                ForEach(split) { s in
                    HStack(spacing: 6) {
                        Circle().fill(SourceColor.of(s.source)).frame(width: 8, height: 8)
                        Text("\(s.label) \(s.value?.text(digits: spec.digits, signed: spec.signed) ?? "\u{2014}")")
                            .font(.caption2).foregroundColor(SourceColor.of(s.source)).lineLimit(1)
                    }
                }
                MultiSparkline(series: split).frame(height: 36)
            } else if let one = split.first {
                // One device feeds the figure: its name, with no number (the tile's value is that device's),
                // and the line in its colour.
                HStack(spacing: 6) {
                    Circle().fill(SourceColor.of(one.source)).frame(width: 8, height: 8)
                    Text(one.label).font(.caption2).foregroundColor(SourceColor.of(one.source)).lineLimit(1)
                }
                Sparkline(days: metric?.days ?? [], color: SourceColor.of(one.source)).frame(height: 28)
            } else {
                Sparkline(days: metric?.days ?? []).frame(height: 28)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Color(.secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityElement(children: .combine)
        .accessibilityHint("Shows the chart")
    }
}

extension SummaryMetric {
    /// The devices behind the tile's 30-day figure: those with a figure of their own or a day in the window.
    /// None: no device is named (an older server names none for a metric one device feeds). One: the tile
    /// names it. Several: one row and one line each.
    var tileSources: [SummarySource] { sources.filter { $0.value != nil || $0.days.contains { $0.inWindow } } }

    /// The device every value comes from, when the server names exactly one.
    var soleSource: SummarySource? { sources.count == 1 ? sources.first : nil }

    /// The figures of a night, as opposed to a day.
    private var isSleep: Bool {
        field.contains("sleep") || field == "awake_hours_avg_30d" || field == "time_in_bed_hours_avg_30d"
    }

    /// Today's figure is already final: a night's, or a weigh-in's (a reading, not a total that grows).
    private var wholeToday: Bool {
        isSleep || ["body_mass_avg_30d", "body_bmi_avg_30d", "body_fat_pct_avg_30d",
                    "body_water_pct_avg_30d", "muscle_mass_kg_avg_30d", "bone_mass_kg_avg_30d"].contains(field)
    }

    /// The newest day before today that the 30-day figure covers; today is still filling up, so it is
    /// only used when there is nothing earlier. Sleep is dated by the day you wake, so today's is last
    /// night's and is complete; so is a weigh-in.
    var latest: SummaryDay? { latest(today: SummaryDay.today()) }

    func latest(today: String) -> SummaryDay? {
        let dated = days.filter { $0.day != nil }.sorted { $0.date < $1.date }
        let past = dated.filter { $0.date < today || (wholeToday && $0.date == today) }
        let pool = past.isEmpty ? dated : past
        return pool.last { $0.inWindow } ?? pool.last
    }

    /// Which way `latest` went from the average of the window's days before it: flat when they differ by
    /// 10% or less (0.2 for skin temperature, which averages near zero). Nil when there is nothing to
    /// compare: under 3 days to average, or the day is today (sleep and weigh-ins aside).
    func movement(today: String = SummaryDay.today()) -> Movement? {
        guard let last = latest(today: today), last.date < today || wholeToday else { return nil }
        let before = days.filter { $0.inWindow && $0.date < last.date }.map(\.value)
        guard before.count >= 3 else { return nil }
        let average = before.reduce(0, +) / Double(before.count)
        var change = last.value - average
        var limit = 0.2
        if field != "skin_temp_deviation_avg_30d" {
            guard average != 0 else { return nil }
            change /= abs(average)
            limit = 0.10
        }
        if abs(change) <= limit { return .flat }
        return change > 0 ? .up : .down
    }

    /// Whether that movement is good news. Neutral when flat, or when neither direction is plainly better.
    func trend(today: String = SummaryDay.today()) -> Trend {
        guard let higherIsBetter = Trend.higherIsBetter[field], let moved = movement(today: today),
              moved != .flat else { return .neutral }
        return (moved == .up) == higherIsBetter ? .good : .bad
    }
}

enum Movement {
    case up, down, flat

    var symbol: String {
        switch self {
        case .up: return "arrow.up"
        case .down: return "arrow.down"
        case .flat: return "minus"
        }
    }

    var spoken: String {
        switch self {
        case .up: return ", up"
        case .down: return ", down"
        case .flat: return ", about the same"
        }
    }
}

extension SummaryDay {
    /// The phone's own calendar date, written as the server writes a day.
    static func today(_ now: Date = Date(), timeZone: TimeZone = .current) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let c = cal.dateComponents([.year, .month, .day], from: now)
        return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!)
    }
}

enum Trend {
    case good, bad, neutral

    /// The metrics where one direction is plainly better. The others (weight and body composition, light
    /// sleep, time in bed, basal energy, daily heart rate, skin temperature) stay neutral.
    static let higherIsBetter: [String: Bool] = [
        "median_daily_steps_30d": true, "workout_minutes_per_day_30d": true,
        "distance_km_per_day_30d": true, "flights_climbed_per_day_30d": true,
        "active_energy_per_day_30d": true, "total_energy_per_day_30d": true,
        "sedentary_hours_per_day_30d": false,
        "sleep_duration_hours_avg_30d": true, "deep_sleep_hours_avg_30d": true,
        "rem_sleep_hours_avg_30d": true, "sleep_efficiency_pct_avg_30d": true, "awake_hours_avg_30d": false,
        "resting_heart_rate_avg_30d": false, "systolic_bp_avg_30d": false, "diastolic_bp_avg_30d": false,
        "hrv_rmssd_avg_30d": true, "hrv_sdnn_avg_30d": true,
        "oxygen_saturation_min_30d": true, "oxygen_saturation_avg_30d": true,
        "respiratory_rate_avg_30d": false, "vo2_max_avg_30d": true,
        "walking_speed_avg_30d": true, "walking_step_length_avg_30d": true,
        "walking_double_support_pct_avg_30d": false, "walking_hr_avg_30d": false,
    ]

    var color: Color {
        switch self {
        case .good: return Color(red: 0.13, green: 0.55, blue: 0.24)
        case .bad: return Color(red: 0.78, green: 0.16, blue: 0.16)
        case .neutral: return Color(red: 0.08, green: 0.40, blue: 0.75)
        }
    }

    /// Said aloud, so the colour is not the only signal.
    var spoken: String {
        switch self {
        case .good: return ", better than your average"
        case .bad: return ", worse than your average"
        case .neutral: return ""
        }
    }
}

/// "Today", "Yesterday", or the date, for the newest day's number.
func latestDayLabel(_ d: SummaryDay) -> String {
    guard let day = d.day else { return d.date }
    let cal = Calendar.current
    if cal.isDateInToday(day) { return "Today" }
    if cal.isDateInYesterday(day) { return "Yesterday" }
    return day.formatted(.dateTime.month(.abbreviated).day())
}

/// The newest day's number, shown on the right of a tile and of the detail's heading.
private struct LatestValue: View {
    let day: SummaryDay
    let digits: Int
    let unit: String
    var large = false
    var signed = false
    var trend = Trend.neutral
    var movement: Movement?
    private var shown: String { MetricValue.shown(day.value, digits: digits, signed: signed) }
    var body: some View {
        VStack(alignment: .trailing, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                if let movement {
                    Image(systemName: movement.symbol)
                        .font(large ? .system(.title3).weight(.semibold) : .system(.subheadline).weight(.semibold))
                }
                Text(shown)
                    .font(large ? .system(.title, design: .rounded).weight(.semibold)
                                : .system(.title3, design: .rounded).weight(.semibold))
                    .minimumScaleFactor(0.6).lineLimit(1)
            }
            .foregroundColor(trend.color)
            Text(latestDayLabel(day)).font(.caption2).foregroundColor(.secondary).lineLimit(1)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(latestDayLabel(day)): \(shown) \(unit)\(movement?.spoken ?? "")\(trend.spoken)")
    }
}

/// One colour per device, the same on every tile and in the detail chart.
enum SourceColor {
    static func of(_ key: String) -> Color {
        switch key.lowercased() {
        case "oura": return Color(red: 0.49, green: 0.34, blue: 0.76)
        case "whoop": return Color(red: 0.90, green: 0.22, blue: 0.21)
        case "garmin": return Color(red: 0.12, green: 0.53, blue: 0.90)
        case "apple": return Color(red: 0.26, green: 0.63, blue: 0.28)
        default: return Color(red: 0.55, green: 0.43, blue: 0.39)
        }
    }
}

/// Several devices' daily values on one shared scale, so the lines can be compared.
private struct MultiSparkline: View {
    let series: [SummarySource]
    private struct P: Identifiable { let id = UUID(); let key: String; let day: Date; let value: Double }
    var body: some View {
        let points = series.flatMap { s in
            s.days.filter { $0.inWindow }.compactMap { d in d.day.map { P(key: s.source, day: $0, value: d.value) } }
        }
        if points.count >= 2 {
            Chart(points) { p in
                LineMark(x: .value("Day", p.day), y: .value("Value", p.value), series: .value("Device", p.key))
                    .foregroundStyle(SourceColor.of(p.key))
                PointMark(x: .value("Day", p.day), y: .value("Value", p.value))
                    .foregroundStyle(SourceColor.of(p.key)).symbolSize(8)
            }
            .chartXAxis(.hidden).chartYAxis(.hidden)
            .chartYScale(domain: .automatic(includesZero: false))
        } else {
            Color.clear
        }
    }
}

/// The daily values of the 30-day window, small, with no axes.
private struct Sparkline: View {
    let days: [SummaryDay]
    /// The one device's colour when a single device feeds the metric.
    var color = Color.accentColor
    var body: some View {
        let shown = days.filter { $0.inWindow }.compactMap { d in d.day.map { ($0, d.value) } }
        if shown.count >= 2 {
            Chart(shown, id: \.0) { LineMark(x: .value("Day", $0.0), y: .value("Value", $0.1)) }
                .chartXAxis(.hidden).chartYAxis(.hidden)
                .chartYScale(domain: .automatic(includesZero: false))
                .foregroundStyle(color)
        } else {
            Color.clear
        }
    }
}

/// The stretch of the detail chart's calendar on screen: pinched narrower, dragged along, never past the data.
struct ChartZoom {
    static let day: TimeInterval = 86_400
    /// The closest a pinch goes.
    static let shortest = 7 * day

    /// Keeps `window` inside `full`, at least `shortest` long. Nil when that is all of `full`: not zoomed.
    static func clamp(_ window: ClosedRange<Date>, to full: ClosedRange<Date>) -> ClosedRange<Date>? {
        let whole = full.upperBound.timeIntervalSince(full.lowerBound)
        let length = max(window.upperBound.timeIntervalSince(window.lowerBound), min(shortest, whole))
        if length >= whole { return nil }
        let start = min(max(window.lowerBound, full.lowerBound), full.upperBound.addingTimeInterval(-length))
        return start...start.addingTimeInterval(length)
    }

    /// `window` magnified `scale` times, the date `anchor` of the way across it staying where it is.
    static func zoom(_ window: ClosedRange<Date>, by scale: Double, anchor: Double,
                     in full: ClosedRange<Date>) -> ClosedRange<Date>? {
        guard scale > 0 else { return clamp(window, to: full) }
        let length = window.upperBound.timeIntervalSince(window.lowerBound)
        let whole = full.upperBound.timeIntervalSince(full.lowerBound)
        let zoomed = min(max(length / scale, min(shortest, whole)), whole)
        let start = window.lowerBound.addingTimeInterval((length - zoomed) * anchor)
        return clamp(start...start.addingTimeInterval(zoomed), to: full)
    }

    /// `window` dragged `fraction` of its width to the right, which brings earlier days into view.
    static func pan(_ window: ClosedRange<Date>, by fraction: Double, in full: ClosedRange<Date>) -> ClosedRange<Date>? {
        let shift = -fraction * window.upperBound.timeIntervalSince(window.lowerBound)
        return clamp(window.lowerBound.addingTimeInterval(shift)...window.upperBound.addingTimeInterval(shift), to: full)
    }
}

/// One aggregate in full: its chart over the recent days with the 30-day window marked, the
/// average as a dashed line, each device's own series where two or more feed the metric, and the
/// device's name and colour where one does.
private struct MetricDetail: View {
    let spec: Spec
    let metric: SummaryMetric?
    @Environment(\.dismiss) private var dismiss
    @State private var perDevice = false
    /// The days a pinch chose; nil shows them all.
    @State private var zoomed: ClosedRange<Date>?
    /// The days on screen when the pinch or drag under way began.
    @State private var gestureStart: ClosedRange<Date>?
    @GestureState private var pinching = false
    @GestureState private var dragging = false

    private struct Point: Identifiable {
        let id = UUID(); let day: Date; let value: Double; let series: String; let inWindow: Bool
    }

    private var points: [Point] {
        guard let m = metric else { return [] }
        if perDevice && !m.sources.isEmpty {
            return m.sources.flatMap { s in s.days.compactMap { d in
                d.day.map { Point(day: $0, value: d.value, series: s.label, inWindow: d.inWindow) } } }
        }
        return m.days.compactMap { d in
            d.day.map { Point(day: $0, value: d.value, series: spec.label, inWindow: d.inWindow) } }
    }

    /// The code this measure is stored under, so a clinician or researcher can look it up.
    private func codeRow(_ sc: StandardCode) -> some View {
        HStack(spacing: 6) {
            Text("Standard code").font(.footnote).foregroundColor(.secondary)
            if let system = sc.system, let code = sc.code {
                Text("\(system) \(code)").font(.footnote.monospaced()).textSelection(.enabled)
            } else {
                Text("None (no standard code exists for this measure)").font(.footnote).foregroundColor(.secondary)
            }
        }
    }

    private var windowRange: ClosedRange<Date>? {
        guard let w = metric?.window, let a = SummaryDay.parser.date(from: w.start),
              let b = SummaryDay.parser.date(from: w.end), a <= b else { return nil }
        return a...b
    }

    /// Every day the chart can show, with a day's room so the end points are whole.
    private var fullRange: ClosedRange<Date> {
        var dates = points.map(\.day)
        if let r = windowRange { dates += [r.lowerBound, r.upperBound] }
        let first = dates.min() ?? Date(), last = dates.max() ?? Date()
        return first.addingTimeInterval(-ChartZoom.day)...last.addingTimeInterval(ChartZoom.day)
    }

    private var visibleRange: ClosedRange<Date> {
        zoomed.flatMap { ChartZoom.clamp($0, to: fullRange) } ?? fullRange
    }

    /// Pinch to zoom the calendar, and once zoomed drag to move along it. Laid over the plot alone, so
    /// positions are fractions of the calendar's width.
    private func zoomGestures(width: CGFloat) -> some View {
        let pinch = MagnifyGesture()
            .updating($pinching) { _, on, _ in on = true }
            .onChanged { v in
                let start = gestureStart ?? visibleRange
                gestureStart = start
                zoomed = ChartZoom.zoom(start, by: v.magnification, anchor: v.startAnchor.x, in: fullRange)
            }
        let drag = DragGesture(minimumDistance: 12)
            .updating($dragging) { _, on, _ in on = true }
            .onChanged { v in
                // A mostly vertical drag is the page scrolling.
                guard !pinching, width > 0,
                      gestureStart != nil || abs(v.translation.width) > abs(v.translation.height) else { return }
                let start = gestureStart ?? visibleRange
                gestureStart = start
                zoomed = ChartZoom.pan(start, by: v.translation.width / width, in: fullRange)
            }
        return Color.clear
            .contentShape(Rectangle())
            .simultaneousGesture(pinch)
            .simultaneousGesture(drag, including: zoomed == nil ? .subviews : .all)
    }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if let v = metric?.value {
                        HStack(alignment: .top) {
                            HStack(alignment: .firstTextBaseline, spacing: 6) {
                                Text(v.text(digits: spec.digits, signed: spec.signed)).font(.system(.largeTitle, design: .rounded).weight(.bold))
                                Text(spec.unit).foregroundColor(.secondary)
                            }
                            Spacer(minLength: 8)
                            if let day = metric?.latest, case .number = v {
                                LatestValue(day: day, digits: spec.digits, unit: spec.unit, large: true, signed: spec.signed,
                                            trend: metric?.trend() ?? .neutral, movement: metric?.movement())
                            }
                        }
                    }
                    if let agg = metric?.aggregate { Text(agg).font(.footnote).foregroundColor(.secondary) }
                    if let sc = metric?.standardCode { codeRow(sc) }
                    if let one = metric?.soleSource {
                        // One device: nothing to switch between, so it is named here and the line takes its colour.
                        HStack(spacing: 6) {
                            Circle().fill(SourceColor.of(one.source)).frame(width: 8, height: 8)
                            Text("From \(one.label)").font(.footnote).foregroundColor(SourceColor.of(one.source))
                        }
                        .accessibilityElement(children: .combine)
                    }
                    if points.isEmpty {
                        Text("No daily values yet.").foregroundColor(.secondary)
                    } else {
                        if let m = metric, m.sources.count > 1 {
                            Picker("Series", selection: $perDevice) {
                                Text("All devices").tag(false); Text("By device").tag(true)
                            }.pickerStyle(.segmented)
                        }
                        chart.frame(height: 240)
                            .accessibilityZoomAction { action in
                                zoomed = ChartZoom.zoom(visibleRange, by: action.direction == .zoomIn ? 2 : 0.5,
                                                        anchor: 0.5, in: fullRange)
                            }
                        HStack {
                            Text(zoomed == nil ? "Pinch the chart to zoom in." : "Drag the chart to see other days.")
                                .font(.caption).foregroundColor(.secondary)
                            Spacer(minLength: 8)
                            if zoomed != nil { Button("Show all") { zoomed = nil }.font(.caption) }
                        }
                        Text("Shaded: the 30-day window the average covers. Faded points fall outside it.")
                            .font(.caption).foregroundColor(.secondary)
                        if spec.signed {
                            Text("Solid line at 0: your own baseline.").font(.caption).foregroundColor(.secondary)
                        }
                    }
                    if let m = metric, m.sources.count > 1 {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("By device").font(.headline)
                            ForEach(m.sources) { s in
                                HStack { Text(s.label); Spacer()
                                    Text(s.value?.text(digits: spec.digits, signed: spec.signed) ?? "\u{2014}").foregroundColor(.secondary) }
                                    .font(.subheadline)
                            }
                        }
                    }
                }
                .padding()
            }
            .navigationTitle(spec.label)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
    }

    /// The chart, its one line in the device's colour when a single device feeds the metric.
    @ViewBuilder private var chart: some View {
        if let one = metric?.soleSource {
            plot.chartForegroundStyleScale([spec.label: SourceColor.of(one.source)])
        } else {
            plot
        }
    }

    private var plot: some View {
        Chart {
            if let r = windowRange {
                RectangleMark(xStart: .value("From", r.lowerBound), xEnd: .value("To", r.upperBound))
                    .foregroundStyle(Color.accentColor.opacity(0.08))
            }
            if spec.signed {
                // What the days are read against: above the line is over the baseline, below it under.
                RuleMark(y: .value("Baseline", 0.0))
                    .lineStyle(StrokeStyle(lineWidth: 1))
                    .foregroundStyle(Color.secondary.opacity(0.7))
            }
            ForEach(points) { p in
                LineMark(x: .value("Day", p.day), y: .value(spec.label, p.value))
                    .foregroundStyle(by: .value("Series", p.series))
                PointMark(x: .value("Day", p.day), y: .value(spec.label, p.value))
                    .foregroundStyle(by: .value("Series", p.series))
                    .opacity(p.inWindow ? 1 : 0.35)
            }
            if let n = metric?.value?.number, !perDevice {
                RuleMark(y: .value("Average", n))
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 3]))
                    .foregroundStyle(.secondary)
            }
        }
        .chartXScale(domain: visibleRange)
        .chartPlotStyle { $0.clipped() }
        .chartOverlay { proxy in
            GeometryReader { geo in
                if let anchor = proxy.plotFrame {
                    let area = geo[anchor]
                    zoomGestures(width: area.width)
                        .frame(width: area.width, height: area.height)
                        .offset(x: area.minX, y: area.minY)
                }
            }
        }
        .onChange(of: pinching) { _, on in if !on { gestureStart = nil } }
        .onChange(of: dragging) { _, on in if !on { gestureStart = nil } }
        .chartYScale(domain: .automatic(includesZero: spec.signed))
        .chartYAxis {
            AxisMarks(position: .leading, values: .automatic(desiredCount: 5)) { v in
                AxisGridLine()
                AxisTick()
                AxisValueLabel {
                    if let d = v.as(Double.self) {
                        Text(spec.signed ? MetricValue.shown(d, digits: spec.digits, signed: true)
                                         : String(format: "%.\(spec.digits)f", d))
                    }
                }
            }
        }
        .chartYAxisLabel(spec.unit, position: .top, alignment: .leading)
        .chartLegend(perDevice ? .visible : .hidden)
    }
}

/// A note Claude wrote on the server about one section's 30-day values.
/// Open by default; the choice is kept between launches and holds for every section.
private struct NoteCard: View {
    let note: SectionNote
    @AppStorage("tipsExpanded") private var expanded = true
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            NoteHeader(title: "AI-written summary", expanded: $expanded)
            if expanded {
                if !note.summary.isEmpty { Text(note.summary).font(.subheadline) }
                ForEach(note.recommendations, id: \.self) { Text("\u{2022} \($0)").font(.footnote) }
                Text("Written by an AI from your data. Not medical advice; check with your care team.")
                    .font(.caption2).foregroundColor(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Color.accentColor.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
    }
}

/// The heading of an AI-written bubble: tap to collapse or open it.
private struct NoteHeader: View {
    let title: String
    @Binding var expanded: Bool
    var body: some View {
        Button { withAnimation { expanded.toggle() } } label: {
            HStack {
                Label(title, systemImage: "sparkles").font(.caption.weight(.semibold)).foregroundColor(.secondary)
                Spacer()
                Image(systemName: expanded ? "chevron.up" : "chevron.down").font(.caption.weight(.semibold)).foregroundColor(.secondary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityValue(expanded ? "Expanded" : "Collapsed")
        .accessibilityHint(expanded ? "Double tap to collapse" : "Double tap to expand")
    }
}

/// The tips Claude wrote on the server about the recorded workouts: the last 30 days, the last few days, then
/// each tip under its kind in words. Collapses with the section notes (one choice for every bubble).
private struct WorkoutTipsCard: View {
    let tips: WorkoutInsights
    @AppStorage("tipsExpanded") private var expanded = true
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            NoteHeader(title: "AI-written workout tips", expanded: $expanded)
            if expanded {
                if !tips.summary.isEmpty { labelled("Last 30 days", tips.summary) }
                if !tips.recent.isEmpty { labelled("Last few days", tips.recent) }
                ForEach(Array(tips.tips.enumerated()), id: \.offset) { _, tip in
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 4) {
                            Image(systemName: tip.kind.symbol).foregroundColor(tip.kind.tint).accessibilityHidden(true)
                            Text(tip.kind.label).fontWeight(.semibold)
                        }
                        .font(.caption)
                        Text(tip.text).font(.footnote)
                    }
                    .accessibilityElement(children: .combine)
                }
                Text("Written by AI from every device's recorded workouts of the last 30 days. Not medical advice.")
                    .font(.caption2).foregroundColor(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Color.accentColor.opacity(0.1), in: RoundedRectangle(cornerRadius: 12))
    }

    private func labelled(_ label: String, _ text: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).font(.caption.weight(.semibold)).foregroundColor(.secondary)
            Text(text).font(.subheadline)
        }
        .accessibilityElement(children: .combine)
    }
}

/// An icon beside the kind's name; the name itself is always shown as text.
private extension WorkoutInsights.Kind {
    var symbol: String {
        switch self {
        case .doMore: return "arrow.up.circle.fill"
        case .easeOff: return "arrow.down.circle.fill"
        case .keepUp: return "checkmark.circle.fill"
        case .insight: return "lightbulb.fill"
        }
    }
    var tint: Color {
        switch self {
        case .doMore: return .green
        case .easeOff: return .orange
        case .keepUp: return .blue
        case .insight: return .purple
        }
    }
}

/// A row of section names with an underline under the chosen one. Fits all tabs across the screen
/// when they fit (e.g. Activity, Workouts, Sleep, Body, Heart, Gait), and scrolls horizontally when
/// Dynamic Type makes them wider than the screen.
struct SectionTabs: View {
    let titles: [(key: String, title: String)]
    @Binding var selected: String

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 0) {
                ForEach(Array(titles.enumerated()), id: \.element.key) { index, item in
                    if index > 0 { Spacer(minLength: 0) }
                    tabButton(item, horizontalPadding: 8)
                }
            }
            .padding(.horizontal, 6)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 0) {
                    ForEach(titles, id: \.key) { item in
                        tabButton(item, horizontalPadding: 10)
                    }
                }
                .padding(.horizontal, 4)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.systemBackground))
        .overlay(Divider(), alignment: .bottom)
    }

    private func tabButton(_ item: (key: String, title: String), horizontalPadding: CGFloat) -> some View {
        let on = item.key == selected
        return Button { selected = item.key } label: {
            VStack(spacing: 6) {
                Text(item.title)
                    .font(.footnote.weight(on ? .semibold : .regular))
                    .foregroundColor(on ? .accentColor : .secondary)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
                Rectangle().fill(on ? Color.accentColor : Color.clear).frame(height: 2)
            }
            .fixedSize(horizontal: true, vertical: false)
            .padding(.horizontal, horizontalPadding)
            .padding(.top, 10)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? [.isButton, .isSelected] : .isButton)
    }
}

/// The Workouts tab: each recorded activity, newest first, grouped by day, with a device filter
/// when two or more devices have recorded one.
private struct WorkoutsSection: View {
    let workouts: [Workout]?
    let error: String?
    /// The AI tips about these workouts, when the server wrote some.
    let tips: WorkoutInsights?
    @Binding var device: String?

    /// The chosen device, or nil when a refresh dropped it: an absent device is not a filter, so the list never
    /// sticks empty behind a picker that is hidden.
    private var chosen: String? { device.flatMap { d in devices.contains { $0.key == d } ? d : nil } }

    private var devices: [(key: String, label: String)] {
        var seen: [String: String] = [:]
        for w in workouts ?? [] { for d in w.devices where seen[d.source] == nil { seen[d.source] = d.sourceLabel } }
        return seen.map { ($0.key, $0.value) }.sorted { $0.label < $1.label }
    }

    private var shown: [Workout] {
        (workouts ?? []).filter { w in chosen == nil || w.devices.contains { $0.source == chosen } }
    }

    private var days: [(day: Date, items: [Workout])] {
        let cal = Calendar.current
        let grouped = Dictionary(grouping: shown) { cal.startOfDay(for: $0.start) }
        return grouped.keys.sorted(by: >).map { ($0, grouped[$0]!.sorted { $0.start > $1.start }) }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Workouts (90-day)").font(.headline).accessibilityAddTraits(.isHeader)
            if let tips, workouts?.isEmpty == false { WorkoutTipsCard(tips: tips) }
            if devices.count > 1 {
                Picker("Device", selection: Binding(get: { chosen }, set: { device = $0 })) {
                    Text("All devices").tag(String?.none)
                    ForEach(devices, id: \.key) { Text($0.label).tag(String?.some($0.key)) }
                }.pickerStyle(.menu)
            }
            if let error {
                Text("Could not load workouts: \(error)").font(.footnote).foregroundColor(.red)
            }
            if workouts == nil {
                ProgressView().frame(maxWidth: .infinity).padding(.top, 40)
            } else if shown.isEmpty && error == nil {
                Text("No workouts recorded yet. Activities your devices record show here after they sync.")
                    .font(.footnote).foregroundColor(.secondary)
            }
            ForEach(days, id: \.day) { group in
                VStack(alignment: .leading, spacing: 6) {
                    Text(dayLabel(group.day)).font(.subheadline.weight(.semibold)).foregroundColor(.secondary)
                    ForEach(group.items) { WorkoutRow(workout: $0) }
                }
            }
        }
    }

    private func dayLabel(_ d: Date) -> String {
        let cal = Calendar.current
        if cal.isDateInToday(d) { return "Today" }
        if cal.isDateInYesterday(d) { return "Yesterday" }
        return d.formatted(.dateTime.weekday(.wide).month(.abbreviated).day())
    }
}

private struct WorkoutRow: View {
    let workout: Workout

    private var details: String {
        var parts = [duration(workout.durationMinutes)]
        if let km = workout.distanceKm { parts.append("\(km.formatted(.number.precision(.fractionLength(2)))) km") }
        if let kcal = workout.activeEnergyKcal { parts.append("\(kcal.formatted(.number.precision(.fractionLength(0)))) kcal") }
        if let avg = workout.avgHeartRate {
            var hr = "\(avg.formatted(.number.precision(.fractionLength(0)))) bpm avg"
            if let mx = workout.maxHeartRate { hr += ", \(mx.formatted(.number.precision(.fractionLength(0)))) max" }
            parts.append(hr)
        }
        return parts.joined(separator: " · ")
    }

    private func duration(_ minutes: Double) -> String {
        let m = Int(minutes.rounded())
        return m >= 60 ? "\(m / 60) h \(m % 60) min" : "\(m) min"
    }

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Circle().fill(SourceColor.of(workout.source)).frame(width: 10, height: 10).padding(.top, 5)
            VStack(alignment: .leading, spacing: 2) {
                Text(workout.title?.isEmpty == false ? "\(workout.title!) · \(workout.activityLabel)" : workout.activityLabel)
                    .font(.subheadline.weight(.semibold))
                Text("\(workout.start.formatted(date: .omitted, time: .shortened)) · \(workout.deviceLabels)")
                    .font(.caption).foregroundColor(.secondary)
                Text(details).font(.footnote)
            }
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Color(.secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityElement(children: .combine)
    }
}
