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
    @Published var log: [String] = []   // the SDK's own log lines, shown on screen
    @Published var progress = ""        // live sync progress, from the SDK's own status
    private var poller: Timer?
    private var sendingExercise = false

    private let sdk = OpenWearablesHealthSDK.shared
    private let hostKey = "promop.host"

    init() {
        host = UserDefaults.standard.string(forKey: "promop.host") ?? "https://promop-staging.phrame.org"
        sdk.onLog = { [weak self] line in
            print("[HealthSDK] \(line)")
            Task { @MainActor in
                guard let self else { return }
                self.log.append(line)
                if self.log.count > 25 { self.log.removeFirst(self.log.count - 25) }
            }
        }
        sdk.onAuthError = { [weak self] code, msg in
            Task { @MainActor in self?.status = "Auth error \(code): \(msg). Make a new code and reconnect." }
        }
        if let h = UserDefaults.standard.string(forKey: hostKey) {
            sdk.configure(host: h)       // restores the Keychain session, if any
            connected = sdk.isSessionValid
            if connected { status = "Connected."; startPolling() }
        }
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
        if syncing {
            progress = "Sending… \(sent) records sent, \(types) data types finished. Keep the app open."
        } else if initialDone {
            progress = "Up to date. First upload finished. New data is sent automatically in the background."
        } else {
            progress = "Waiting to send (\(sent) records so far). Keep the app open."
        }
    }

    private struct Redeemed: Decodable {
        let access_token: String
        let refresh_token: String
        let user_id: String
    }

    func connect() async {
        busy = true; defer { busy = false }
        let base = host.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let url = URL(string: base + "/api/v1/invitation-code/redeem") else {
            status = "That host is not a valid URL."; return
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let clean = code.trimmingCharacters(in: .whitespaces).uppercased()
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["code": clean])
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            guard let http = resp as? HTTPURLResponse else { status = "No response."; return }
            guard http.statusCode == 200 else {
                status = http.statusCode == 404
                    ? "That code is not valid or has expired. Make a new one on the Wearables tab."
                    : "Promop answered \(http.statusCode)."
                return
            }
            let t = try JSONDecoder().decode(Redeemed.self, from: data)
            UserDefaults.standard.set(base, forKey: hostKey)
            sdk.configure(host: base)
            sdk.signIn(userId: t.user_id, accessToken: t.access_token,
                       refreshToken: t.refresh_token, apiKey: nil)
            // The SDK keeps its tokens only in the Keychain. If the app is unsigned (or lacks
            // a team) the write fails silently, and sync then says "not signed in".
            guard sdk.isSessionValid else {
                status = "The Keychain refused the sign-in (the app is not code-signed). Set your Apple team under Signing & Capabilities and run again. The code you just used is spent: make a new one."
                return
            }
            status = "Signed in. Asking for Health access…"
            sdk.requestAuthorization(types: WatchTypes.sdkTypes) { [weak self] _ in
                self?.sdk.startBackgroundSync(syncDaysBack: 30) { started in
                    Task { @MainActor in
                        self?.connected = started
                        self?.status = started ? "Connected."
                                               : "Could not start background sync. See the SDK log below."
                        if started { self?.startPolling(); await self?.sendExerciseTime() }
                    }
                }
            }
            code = ""
        } catch {
            status = "Could not reach Promop: \(error.localizedDescription)"
        }
    }

    /// Exercise minutes are the one thing the SDK cannot send, so the app sends them itself:
    /// when it connects and each time it comes to the front.
    func sendExerciseTime() async {
        // Connecting and coming to the front can both ask at once: one send at a time, so
        // two reads never share an anchor.
        guard connected, !sendingExercise else { return }
        sendingExercise = true; defer { sendingExercise = false }
        do {
            let sent = try await ExerciseSender.send(host: host)
            if sent > 0 { log.append("Sent \(sent) exercise-time records.") }
        } catch {
            log.append("Exercise time not sent: \(error.localizedDescription)")
        }
    }

    func disconnect() {
        ExerciseSender.reset()
        sdk.stopBackgroundSync()
        sdk.signOut()
        poller?.invalidate(); progress = ""
        connected = false
        status = "Disconnected."
    }
}
