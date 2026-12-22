import BackgroundTasks
import Combine
import HealthKit
import UIKit
import UserNotifications
import OpenWearablesHealthSDK

/// Keeps sync alive for the whole process, with or without a window.
///
/// iOS can launch the app in the background (HealthKit background delivery, a background task)
/// without ever creating a scene, so nothing here may depend on a view. `start()` runs from
/// `application(_:didFinishLaunchingWithOptions:)`: it configures the SDK (which restores its
/// HealthKit observers and background tasks), registers the app's own background task and
/// watches Apple Exercise Time, which the SDK cannot send.
///
/// It also re-asserts sync whenever asked (`reassert`): the SDK only restores itself when its
/// own "active" flag is still set, and only uploads when HealthKit or iOS wakes it, so a sync
/// that has stopped for any reason is started again the next time the app runs.
@MainActor
final class SyncEngine: ObservableObject {
    static let shared = SyncEngine()

    static let hostKey = "promop.host"
    static let appleHealthKey = "promop.appleHealthSync"
    /// The app's own background task. Listed in `BGTaskSchedulerPermittedIdentifiers`.
    /// A processing task, not an app-refresh task: iOS keeps one pending refresh request per
    /// app and the SDK already uses it.
    static let taskId = "org.phrame.promopsync.task.sync"
    /// After this long without a successful upload the app says so and asks to be opened.
    static let staleAfter: TimeInterval = 24 * 3600

    private static let lastSentKey = "promop.lastSentAt"
    private static let reminderId = "promop.sync.stale"
    private static let reassertEvery: TimeInterval = 5 * 60
    private static let taskEvery: TimeInterval = 4 * 3600

    enum Trigger { case foreground, background, manual }
    enum Outcome { case started, alreadySyncing, tooSoon, notConnected }

    /// The SDK's log lines and the app's own, newest last.
    @Published private(set) var log: [String] = []
    /// When Promop last accepted an upload from this phone (the SDK's or exercise time).
    @Published private(set) var lastSent: Date?
    @Published private(set) var authError: String?

    private let sdk = OpenWearablesHealthSDK.shared
    private let store = HKHealthStore()
    private var started = false
    private var lastReassert: Date?
    private var sendingExercise = false
    private var exerciseObserver: HKObserverQuery?
    private var lastReminderScheduled: Date?

    private init() {
        lastSent = UserDefaults.standard.object(forKey: Self.lastSentKey) as? Date
    }

    var savedHost: String? { UserDefaults.standard.string(forKey: Self.hostKey) }
    /// True when this phone has a Promop token in the Keychain (can read Wearables from Promop).
    var hasToken: Bool { savedHost != nil && sdk.isSessionValid }
    /// True when Apple Health sync is connected on this phone (not merely reading Garmin/Oura/WHOOP).
    var connected: Bool {
        hasToken && (sdk.isSyncActive || UserDefaults.standard.bool(forKey: Self.appleHealthKey))
    }
    var isStale: Bool {
        guard let lastSent else { return false }
        return Date().timeIntervalSince(lastSent) > Self.staleAfter
    }

    // MARK: Launch

    /// Call before the app finishes launching. Safe to call again.
    func start() {
        guard !started else { return }
        started = true

        // Touching `shared` above registered the SDK's background task handlers, which iOS
        // requires before launch ends. `.always`: at the default level the SDK is silent in
        // release builds, and its "upload ... status=200" line is the only public sign that
        // an upload succeeded.
        sdk.logLevel = .always
        sdk.onLog = { [weak self] line in
            print("[HealthSDK] \(line)")
            let uploaded = SyncEngine.isAcceptedUpload(line)
            Task { @MainActor in
                self?.append(line)
                if uploaded { self?.markSent() }
            }
        }
        sdk.onAuthError = { [weak self] code, msg in
            Task { @MainActor in
                self?.authError = "Auth error \(code): \(msg). Make a new code and reconnect."
            }
        }

        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.taskId, using: nil) { task in
            Task { @MainActor in SyncEngine.shared.run(task) }
        }

        guard let host = savedHost else { return }
        sdk.configure(host: host)      // restores the session, observers and background tasks
        guard connected else { return }
        startExerciseObserver()
        scheduleTask()
        if UIApplication.shared.applicationState == .background {
            // Woken without a window. If the SDK's flag was lost, configure() restored
            // nothing, so start sync again here.
            if !sdk.isSyncActive { reassert(.background) }
            Task { await sendExercise() }
        }
    }

    /// The SDK logs every upload as `upload=<stage> req=… status=<code>`.
    nonisolated static func isAcceptedUpload(_ line: String) -> Bool {
        line.hasPrefix("upload=") && line.contains(" status=2") && !line.contains("error=")
    }

    // MARK: Sync

    /// Sets the tracked types again and starts background sync, which re-registers the
    /// HealthKit observers, reschedules the background tasks, sets the SDK's active flag and
    /// uploads what is new. Never while a sync is running (that includes the first full
    /// export), and automatic calls at most once every few minutes.
    @discardableResult
    func reassert(_ trigger: Trigger) -> Outcome {
        guard connected else { return .notConnected }
        if isSyncing { return .alreadySyncing }
        if trigger != .manual, let last = lastReassert,
           Date().timeIntervalSince(last) < Self.reassertEvery { return .tooSoon }
        lastReassert = Date()

        let begin: () -> Void = { [weak self] in
            guard let self, !self.isSyncing else { return }
            self.sdk.startBackgroundSync(syncDaysBack: 30) { ok in
                if !ok { Task { @MainActor in self.append("Could not start background sync.") } }
            }
        }
        if trigger == .background {
            begin()       // types were restored by configure(); no Health sheet without a window
        } else {
            // Saves the type list (so types added in an update are tracked) and shows the
            // Health sheet only for types never asked about.
            sdk.requestAuthorization(types: WatchTypes.sdkTypes) { _ in begin() }
            askForReminders()
        }
        scheduleTask()
        return .started
    }

    /// Forgets how far each data type was sent, so the last 30 days are read from Health and
    /// uploaded again from the start. Promop recognises records it already holds, so nothing
    /// is counted twice. Not while a sync is running: that run would save its place again.
    @discardableResult
    func resendAll() -> Outcome {
        guard connected else { return .notConnected }
        if isSyncing { return .alreadySyncing }
        lastReassert = Date()
        append("Sending everything again.")
        ExerciseSender.reset()
        // Saves the type list first: the SDK only forgets the types it tracks.
        sdk.requestAuthorization(types: WatchTypes.sdkTypes) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                let wasActive = self.sdk.isSyncActive
                self.sdk.resetAnchors()      // starts the full export itself when sync is active
                if !wasActive {
                    self.sdk.startBackgroundSync(syncDaysBack: 30) { ok in
                        if !ok { Task { @MainActor in self.append("Could not start background sync.") } }
                    }
                }
                await self.sendExercise()
            }
        }
        scheduleTask()
        return .started
    }

    /// Call after a code was redeemed and sync was started by hand.
    func didConnect() {
        UserDefaults.standard.set(true, forKey: Self.appleHealthKey)
        lastReassert = Date()
        authError = nil
        scheduleTask()
        askForReminders()
    }

    func didDisconnect() {
        UserDefaults.standard.removeObject(forKey: Self.appleHealthKey)
        if let q = exerciseObserver { store.stop(q); exerciseObserver = nil }
        if let type = HKObjectType.quantityType(forIdentifier: .appleExerciseTime) {
            store.disableBackgroundDelivery(for: type) { _, _ in }
        }
        ExerciseSender.reset()
        UNUserNotificationCenter.current()
            .removePendingNotificationRequests(withIdentifiers: [Self.reminderId])
        UserDefaults.standard.removeObject(forKey: Self.lastSentKey)
        lastSent = nil
        lastReassert = nil
    }

    var isSyncing: Bool { sdk.getSyncStatus()["isSyncing"] as? Bool ?? false }

    func markSent() {
        let now = Date()
        lastSent = now
        UserDefaults.standard.set(now, forKey: Self.lastSentKey)
        scheduleReminder()
    }

    func append(_ line: String) {
        log.append(line)
        if log.count > 25 { log.removeFirst(log.count - 25) }
    }

    // MARK: Exercise time

    /// Exercise minutes are the one thing the SDK cannot send, so the app sends them itself.
    /// One send at a time, so two reads never share an anchor.
    func sendExercise() async {
        guard connected, !sendingExercise, let host = savedHost else { return }
        sendingExercise = true
        defer { sendingExercise = false }
        // Without this iOS may suspend a backgrounded app in the middle of the POST.
        var bg = UIBackgroundTaskIdentifier.invalid
        bg = UIApplication.shared.beginBackgroundTask(withName: "promop_exercise") {
            UIApplication.shared.endBackgroundTask(bg); bg = .invalid
        }
        defer { if bg != .invalid { UIApplication.shared.endBackgroundTask(bg) } }
        do {
            let sent = try await ExerciseSender.send(host: host)
            if sent > 0 { append("Sent \(sent) exercise-time records."); markSent() }
            startExerciseObserver()    // access has been asked for by now
        } catch {
            append("Exercise time not sent: \(error.localizedDescription)")
        }
    }

    /// Has iOS wake the app when new exercise minutes are written, as the SDK does for its
    /// own types. Also fires once when registered, so every launch sends what is new.
    private func startExerciseObserver() {
        guard exerciseObserver == nil, HKHealthStore.isHealthDataAvailable(),
              let type = HKObjectType.quantityType(forIdentifier: .appleExerciseTime) else { return }
        let query = HKObserverQuery(sampleType: type, predicate: nil) { _, done, error in
            guard error == nil else { done(); return }
            Task { @MainActor in
                await SyncEngine.shared.sendExercise()
                done()
            }
        }
        store.execute(query)
        exerciseObserver = query
        store.enableBackgroundDelivery(for: type, frequency: .hourly) { _, _ in }
    }

    // MARK: The app's own background task

    /// Asks iOS to run the app again in a few hours. iOS picks the moment and may not run it
    /// at all; it is a safety net behind HealthKit's own wake-ups, not a schedule.
    func scheduleTask() {
        guard connected else { return }
        let request = BGProcessingTaskRequest(identifier: Self.taskId)
        request.requiresNetworkConnectivity = true
        request.requiresExternalPower = false
        request.earliestBeginDate = Date(timeIntervalSinceNow: Self.taskEvery)
        do { try BGTaskScheduler.shared.submit(request) }
        catch { print("[PromopSync] background task not scheduled: \(error.localizedDescription)") }
    }

    private func run(_ task: BGTask) {
        scheduleTask()
        let work = Task { @MainActor in
            reassert(.background)
            await sendExercise()
            // startBackgroundSync returns at once; give its upload up to a minute.
            var waited = 0
            while isSyncing, !Task.isCancelled, waited < 60 {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                waited += 1
            }
            task.setTaskCompleted(success: !Task.isCancelled)
        }
        task.expirationHandler = { work.cancel() }
    }

    // MARK: Reminder

    /// Asked only once a phone is connected; iOS shows its prompt a single time.
    private func askForReminders() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { granted, _ in
            guard granted else { return }
            Task { @MainActor in SyncEngine.shared.scheduleReminder(force: true) }
        }
    }

    /// One local notification, a day after the last successful upload. Every upload pushes it
    /// back, so it only appears when nothing was sent for a day. It is the one thing that
    /// still works when the app was force-quit, because iOS will not wake the app then.
    private func scheduleReminder(force: Bool = false) {
        guard connected else { return }
        if !force, let last = lastReminderScheduled, Date().timeIntervalSince(last) < 15 * 60 { return }
        lastReminderScheduled = Date()
        // A day after the last upload; if that has passed already (the app is open and says
        // so on screen), a day from now.
        let due = (lastSent ?? Date()).addingTimeInterval(Self.staleAfter).timeIntervalSinceNow
        let content = UNMutableNotificationContent()
        content.title = "PHRAME"
        content.body = "Nothing has been sent to Promop for a day. Unlock your phone and open PHRAME to send your data."
        content.sound = .default
        let request = UNNotificationRequest(
            identifier: Self.reminderId, content: content,
            trigger: UNTimeIntervalNotificationTrigger(timeInterval: due > 60 ? due : Self.staleAfter,
                                                       repeats: false))
        UNUserNotificationCenter.current().add(request)    // same identifier: replaces the pending one
    }
}
