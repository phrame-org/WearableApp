import Combine
import Foundation
import OpenWearablesHealthSDK

/// Redeems a Promop invitation code, hands the tokens to the Open Wearables SDK,
/// asks for HealthKit access and starts background sync.
@MainActor
final class SyncModel: ObservableObject {
    @Published var host: String
    @Published var code = ""
    @Published var status = ""
    @Published var connected = false
    @Published var busy = false
    /// False until the member has been through onboarding (server, account, wearable). Phones
    /// that were connected before onboarding existed count as done.
    @Published var onboarded = false
    @Published var log: [String] = []   // the SDK's own log lines, shown on screen
    @Published var progress = ""        // live sync progress, from the SDK's own status
    @Published var lastSent: Date?      // last upload Promop accepted, as far as the app knows
    private var poller: Timer?
    private var seenSentCount: Int?

    private let sdk = OpenWearablesHealthSDK.shared
    private let engine = SyncEngine.shared

    init() {
        host = UserDefaults.standard.string(forKey: SyncEngine.hostKey) ?? AccountAPI.defaultHost
        // The engine configured the SDK when the process launched (there may have been no
        // window then) and owns its log and auth-error hooks; the screen mirrors them.
        engine.start()
        engine.$log.assign(to: &$log)
        engine.$lastSent.assign(to: &$lastSent)
        engine.$authError.compactMap { $0 }.assign(to: &$status)
        connected = engine.connected
        onboarded = connected || UserDefaults.standard.bool(forKey: Self.onboardedKey)
        if connected { status = "Connected."; startPolling() }
    }

    /// True when connected and nothing has reached Promop for more than a day.
    var stale: Bool { connected && engine.isStale }

    /// Every time the app comes to the front: start sync again if it stopped, upload what is
    /// new, and send exercise time.
    func cameToFront() {
        guard connected else { return }
        engine.reassert(.foreground)
        Task { await sendExerciseTime() }
    }

    func syncNow() {
        switch engine.reassert(.manual) {
        case .started: status = "Sync started. Keep the app open until it says it is up to date."
        case .alreadySyncing: status = "A sync is already running."
        case .tooSoon, .notConnected: break
        }
        refreshProgress()
        Task { await sendExerciseTime() }
    }

    /// Uploads the last 30 days again from the start, for when Promop is missing data that
    /// the Health app on this phone does hold.
    func resendAll() {
        switch engine.resendAll() {
        case .started: status = "Sending the last 30 days again. Keep the app open until it says it is up to date."
        case .alreadySyncing: status = "A sync is running. Wait until it says it is up to date, then try again."
        case .tooSoon, .notConnected: break
        }
        seenSentCount = nil
        refreshProgress()
    }

    /// Reads the SDK's sync status every few seconds so the screen shows real progress.
    private func startPolling() {
        poller?.invalidate()
        poller = Timer.scheduledTimer(withTimeInterval: 3, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.refreshProgress() }
        }
        refreshProgress()
    }

    private func refreshProgress() {
        guard connected else { progress = ""; return }
        let st = sdk.getSyncStatus()
        let sent = st["sentCount"] as? Int ?? 0
        let types = st["completedTypes"] as? Int ?? 0
        let syncing = st["isSyncing"] as? Bool ?? false
        let initialDone = st["initialExportDone"] as? Bool ?? false
        // A second sign of a successful upload, besides the SDK's log line: its sent count rose.
        if let seen = seenSentCount, sent > seen { engine.markSent() }
        seenSentCount = sent
        if syncing {
            progress = "Sending… \(sent) records sent, \(types) data types finished. Keep the app open."
        } else if initialDone {
            progress = "Up to date. First upload finished. New data is sent automatically in the background."
        } else {
            progress = "Waiting to send (\(sent) records so far). Keep the app open."
        }
    }


    /// Connects with a code made on the web Wearables tab (the "Advanced" route).
    func connect() async {
        busy = true; defer { busy = false }
        guard let base = AccountAPI.normalized(host) else { status = "That host is not a valid URL."; return }
        let clean = code.trimmingCharacters(in: .whitespaces).uppercased()
        if await redeemAndStart(base: base, code: clean) { code = "" }
    }

    /// Signs in to the chosen server (used by onboarding). Returns an error message, or nil.
    func signIn(email: String, password: String) async -> String? {
        guard let base = AccountAPI.normalized(host) else { return "That host is not a valid URL." }
        do {
            try await AccountAPI.signIn(base: base, email: email, password: password)
            UserDefaults.standard.set(email, forKey: Self.accountKey)
            return nil
        } catch { return error.localizedDescription }
    }

    /// With the account signed in, makes a code for its record and connects Apple Health.
    func connectThisPhone() async -> String? {
        guard let base = AccountAPI.normalized(host) else { return "That host is not a valid URL." }
        busy = true; defer { busy = false }
        do {
            let c = try await AccountAPI.makeCode(base: base)
            return await redeemAndStart(base: base, code: c) ? nil : (status.isEmpty ? "Could not connect." : status)
        } catch { return error.localizedDescription }
    }

    static let accountKey = "promop.account"
    static let onboardedKey = "promop.onboarded"

    func finishOnboarding() {
        UserDefaults.standard.set(true, forKey: Self.onboardedKey)
        onboarded = true
    }

    /// Back to the first onboarding step, to pick another server or wearable.
    func restartOnboarding() {
        UserDefaults.standard.set(false, forKey: Self.onboardedKey)
        onboarded = false
    }
    var accountEmail: String? { UserDefaults.standard.string(forKey: Self.accountKey) }

    private struct Redeemed: Decodable {
        let access_token: String
        let refresh_token: String
        let user_id: String
    }

    private func redeemAndStart(base: String, code clean: String) async -> Bool {
        guard let url = URL(string: base + "/api/v1/invitation-code/redeem") else {
            status = "That host is not a valid URL."; return false
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["code": clean])
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            guard let http = resp as? HTTPURLResponse else { status = "No response."; return false }
            guard http.statusCode == 200 else {
                status = http.statusCode == 404
                    ? "That code is not valid or has expired. Set this phone up again from the Sync tab."
                    : "Promop answered \(http.statusCode)."
                return false
            }
            let t = try JSONDecoder().decode(Redeemed.self, from: data)
            UserDefaults.standard.set(base, forKey: SyncEngine.hostKey)
            sdk.configure(host: base)
            sdk.signIn(userId: t.user_id, accessToken: t.access_token,
                       refreshToken: t.refresh_token, apiKey: nil)
            // The SDK keeps its tokens only in the Keychain. If the app is unsigned (or lacks
            // a team) the write fails silently, and sync then says "not signed in".
            guard sdk.isSessionValid else {
                status = "The Keychain refused the sign-in (the app is not code-signed). Set your Apple team under Signing & Capabilities and run again. The code you just used is spent: make a new one."
                return false
            }
            status = "Signed in. Asking for Health access…"
            let started: Bool = await withCheckedContinuation { cont in
                sdk.requestAuthorization(types: WatchTypes.sdkTypes) { [weak self] _ in
                    self?.sdk.startBackgroundSync(syncDaysBack: 30) { ok in cont.resume(returning: ok) }
                        ?? cont.resume(returning: false)
                }
            }
            connected = started
            status = started ? "Connected." : "Could not start background sync. See the SDK log below."
            if started {
                engine.didConnect()
                startPolling()
                await sendExerciseTime()
            }
            return started
        } catch {
            status = "Could not reach Promop: \(error.localizedDescription)"
            return false
        }
    }

    /// Exercise minutes are the one thing the SDK cannot send, so the app sends them itself:
    /// when it connects, each time it comes to the front, and when iOS wakes it in the
    /// background (see `SyncEngine`).
    func sendExerciseTime() async {
        guard connected else { return }
        await engine.sendExercise()
    }

    /// Deletes the account on the server first; only when that succeeds does this phone disconnect.
    /// Returns an error message, or nil.
    func deleteAccount() async -> String? {
        guard let base = AccountAPI.normalized(host) else { return "That host is not a valid URL." }
        busy = true; defer { busy = false }
        do { try await AccountAPI.deleteAccount(base: base) } catch { return error.localizedDescription }
        disconnect()
        return nil
    }

    func disconnect() {
        sdk.stopBackgroundSync()     // also cancels the app's own background task
        sdk.signOut()
        engine.didDisconnect()
        poller?.invalidate(); progress = ""; seenSentCount = nil
        connected = false
        status = "Disconnected."
        if let base = AccountAPI.normalized(host) { Task { await AccountAPI.signOut(base: base) } }
        UserDefaults.standard.removeObject(forKey: Self.accountKey)
        restartOnboarding()
    }
}
