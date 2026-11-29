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

    private let sdk = OpenWearablesHealthSDK.shared
    private let hostKey = "promop.host"

    init() {
        host = UserDefaults.standard.string(forKey: "promop.host") ?? "https://promop.example.org"
        sdk.onLog = { print("[HealthSDK] \($0)") }
        sdk.onAuthError = { [weak self] code, msg in
            Task { @MainActor in self?.status = "Auth error \(code): \(msg). Make a new code and reconnect." }
        }
        if let h = UserDefaults.standard.string(forKey: hostKey) {
            sdk.configure(host: h)       // restores the Keychain session, if any
            connected = sdk.isSessionValid
            if connected { status = "Connected." }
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
            status = "Signed in. Asking for Health access…"
            sdk.requestAuthorization(types: [
                .steps, .heartRate, .restingHeartRate, .heartRateVariabilitySDNN,
                .oxygenSaturation, .respiratoryRate, .vo2Max, .sleep,
                .activeEnergy, .bodyMass,
            ]) { [weak self] _ in
                self?.sdk.startBackgroundSync(syncDaysBack: 30) { started in
                    Task { @MainActor in
                        self?.connected = started
                        self?.status = started ? "Syncing. Data appears in Promop within minutes."
                                               : "Could not start background sync."
                    }
                }
            }
            code = ""
        } catch {
            status = "Could not reach Promop: \(error.localizedDescription)"
        }
    }

    func disconnect() {
        sdk.stopBackgroundSync()
        sdk.signOut()
        connected = false
        status = "Disconnected."
    }
}
