import SwiftUI
import WebKit

/// The three wearable clouds Promop connects to by OAuth. Same routes for each:
/// `<slug>/connection/`, `<slug>/oauth/start/`, and (Oura, WHOOP) `<slug>/sync/`.
enum WearableService: String, CaseIterable, Identifiable {
    case garmin, oura, whoop
    var id: String { rawValue }
    var name: String { self == .oura ? "Oura" : self == .whoop ? "WHOOP" : "Garmin" }
    var hasSync: Bool { self != .garmin }   // Garmin pushes new days by itself
    var blurb: String {
        switch self {
        case .garmin: return "Your Garmin Connect account sends each new day to Promop by itself after your watch syncs."
        case .oura: return "Promop reads your sleep, readiness and activity from your Oura account."
        case .whoop: return "Promop reads your recovery, sleep, strain and workouts from your WHOOP account."
        }
    }
}

struct ConnectionStatus: Equatable {
    var configured = true
    var connected = false
    var lastSyncAt: String?
}

enum ConnectOutcome: Equatable {
    case connected, denied, inUse, error

    /// The page Promop sends the browser back to (`/?garmin=connected`), or nil for any other page.
    static func parse(_ url: URL, base: String, service: WearableService) -> ConnectOutcome? {
        guard let b = URL(string: base), url.host == b.host,
              let c = URLComponents(url: url, resolvingAgainstBaseURL: false),
              c.path.isEmpty || c.path == "/",
              let value = c.queryItems?.first(where: { $0.name == service.rawValue })?.value else { return nil }
        switch value {
        case "connected": return .connected
        case "denied": return .denied
        case "in_use": return .inUse
        default: return .error
        }
    }

    func message(_ s: WearableService) -> String {
        switch self {
        case .connected: return "Your \(s.name) account is connected. New data arrives here after your device next syncs with \(s.name)."
        case .denied: return "\(s.name) did not connect your account: access was not approved on \(s.name)’s page."
        case .inUse: return "That \(s.name) account is already connected to another record here."
        case .error: return "Your \(s.name) account could not be connected. Please try again."
        }
    }
}

extension AccountAPI {
    static func connection(base: String, _ s: WearableService) async throws -> ConnectionStatus {
        let (data, code) = try await send(base, "/api/v1/\(s.rawValue)/connection/", method: "GET")
        guard code == 200, let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw AccountError.message(failure(data, code))
        }
        return ConnectionStatus(configured: o["configured"] as? Bool ?? true,
                                connected: o["connected"] as? Bool ?? false,
                                lastSyncAt: o["last_sync_at"] as? String)
    }

    /// Promop's consent page for the signed-in patient. The consent is tied to this session's cookie.
    static func startConnect(base: String, _ s: WearableService) async throws -> URL {
        let (data, code) = try await send(base, "/api/v1/\(s.rawValue)/oauth/start/", method: "POST", body: [:])
        guard code == 200, let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let text = o["authorize_url"] as? String, let url = URL(string: text) else {
            throw AccountError.message(failure(data, code))
        }
        return url
    }

    /// Returns true when the service was told to stop sending.
    @discardableResult
    static func disconnect(base: String, _ s: WearableService) async throws -> Bool {
        let (data, code) = try await send(base, "/api/v1/\(s.rawValue)/connection/", method: "DELETE", body: [:])
        guard code == 200 else { throw AccountError.message(failure(data, code)) }
        let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        return o?["\(s.rawValue)_notified"] as? Bool ?? true
    }

    /// Whether Promop can keep, and does keep, this account's Garmin Connect Personal API key. Never the key.
    static func garminKey(base: String, forget: Bool = false) async throws -> GarminKey {
        let (data, code) = try await send(base, "/api/v1/patient-records/garmin-key/",
                                          method: forget ? "DELETE" : "GET", body: forget ? [:] : nil)
        guard code == 200 else { throw AccountError.message(failure(data, code)) }
        let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        return GarminKey(canSave: o?["can_save"] as? Bool ?? false, saved: o?["saved"] as? Bool ?? false)
    }

    /// Garmin pushes only new days by itself, so the past is read the way Promop's website does: with the
    /// patient's own Garmin Connect Personal API key, for 1 to 90 days. With no `apiKey` the one Promop
    /// saved is used. Promop reads Garmin while this waits, so it can take a minute or two.
    /// Returns a sentence for the screen.
    static func garminHistory(base: String, apiKey: String?, remember: Bool, days: Int) async throws -> String {
        var body: [String: Any] = ["days": days, "remember": remember]
        if let key = apiKey?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty { body["api_key"] = key }
        let (data, code) = try await send(base, "/api/v1/patient-records/sync-garmin/", method: "POST", body: body, timeout: 300)
        guard code == 200 else { throw AccountError.message(failure(data, code)) }
        let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        let created = o?["samples_created"] as? Int ?? 0
        let same = o?["duplicates_skipped"] as? Int ?? 0
        let from = o?["start_date"] as? String ?? "", to = o?["end_date"] as? String ?? ""
        let failed = o?["datasets_failed"] as? [String] ?? []
        let labels = ["hrv": "HRV", "sleep": "sleep", "vo2_max": "VO2 max"]
        var text = "Read \(from.isEmpty ? "\(days) days" : "\(from) to \(to)") from Garmin Connect: "
            + "\(created) new value\(created == 1 ? "" : "s")" + (same > 0 ? " (\(same) already there)" : "") + "."
        if !failed.isEmpty { text += " Garmin did not return \(failed.map { labels[$0] ?? $0 }.joined(separator: ", "))." }
        if o?["key_saved"] as? Bool == true { text += " Your key is saved for next time." }
        return text
    }

    /// Reads the account's own record id (what a sync names).
    static func ownPersonId(base: String) async throws -> Int {
        let (data, code) = try await send(base, "/api/v1/user/", method: "GET")
        guard code == 200, let u = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["user"] as? [String: Any],
              let id = (u["own_patient_person_id"] as? NSNumber) ?? (u["person_id"] as? NSNumber) else {
            throw AccountError.message(code == 200 ? "No patient record for this account." : failure(data, code))
        }
        return id.intValue
    }

    /// Oura and WHOOP read their days when asked. Returns a sentence for the screen.
    static func syncService(base: String, _ s: WearableService) async throws -> String {
        let id = try await ownPersonId(base: base)
        let (data, code) = try await send(base, "/api/v1/\(s.rawValue)/sync/", method: "POST", body: ["person_id": id])
        guard (200...299).contains(code) else { throw AccountError.message(failure(data, code)) }
        let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        if let n = o?["samples_created"] as? Int { return "Synced from \(s.name): \(n) new value\(n == 1 ? "" : "s")." }
        if (o?["skipped"] as? String) == "recent" { return "Already synced a moment ago." }
        return "Synced from \(s.name)."
    }
}

/// What Promop says about a saved Garmin Connect Personal API key: whether it can keep one, and does.
struct GarminKey: Equatable {
    var canSave = false
    var saved = false
}

@MainActor
final class ConnectedAccountsModel: ObservableObject {
    @Published var status: [WearableService: ConnectionStatus] = [:]
    @Published var message: [WearableService: String] = [:]
    @Published var busy: Set<WearableService> = []
    @Published var consent: (service: WearableService, url: URL)?
    /// The Garmin history sheet: open or not, and what Promop says about a saved key (nil until it answers).
    @Published var historyOpen = false
    @Published var garminKey: GarminKey?

    func refresh(base: String) async {
        for s in WearableService.allCases {
            if let st = try? await AccountAPI.connection(base: base, s) { status[s] = st }
        }
    }

    func connect(_ s: WearableService, base: String) async {
        busy.insert(s); message[s] = nil
        defer { busy.remove(s) }
        do { consent = (s, try await AccountAPI.startConnect(base: base, s)) }
        catch { message[s] = error.localizedDescription }
    }

    func finished(_ outcome: ConnectOutcome, _ s: WearableService, base: String) async {
        consent = nil
        message[s] = outcome.message(s)
        await refresh(base: base)
    }

    func disconnect(_ s: WearableService, base: String) async {
        busy.insert(s); defer { busy.remove(s) }
        do {
            let told = try await AccountAPI.disconnect(base: base, s)
            message[s] = told ? "Your \(s.name) account is disconnected. \(s.name) has been told to stop sending data."
                : "Your \(s.name) account is disconnected here, but \(s.name) could not be told. Remove the app in \(s.name) to stop it sending."
            await refresh(base: base)
        } catch { message[s] = error.localizedDescription }
    }

    func openHistory(base: String) async {
        garminKey = nil; historyOpen = true
        garminKey = (try? await AccountAPI.garminKey(base: base)) ?? GarminKey()
    }

    func forgetKey(base: String) async {
        if let k = try? await AccountAPI.garminKey(base: base, forget: true) { garminKey = k }
    }

    /// Read `days` of Garmin history through the patient's own key (blank: the one Promop saved).
    func syncHistory(apiKey: String, remember: Bool, days: Int, base: String) async {
        let s = WearableService.garmin
        historyOpen = false; busy.insert(s); defer { busy.remove(s) }
        message[s] = "Reading \(days) days from Garmin Connect. This can take a minute or two."
        do { message[s] = try await AccountAPI.garminHistory(base: base, apiKey: apiKey, remember: remember, days: days); await refresh(base: base) }
        catch { message[s] = error.localizedDescription }
    }

    func sync(_ s: WearableService, base: String) async {
        busy.insert(s); defer { busy.remove(s) }
        do { message[s] = try await AccountAPI.syncService(base: base, s); await refresh(base: base) }
        catch { message[s] = error.localizedDescription }
    }
}

struct SettingsView: View {
    @EnvironmentObject var model: SyncModel
    @StateObject private var accounts = ConnectedAccountsModel()
    @State private var confirm: WearableService?
    @State private var confirmDelete = false
    @State private var confirmSignOut = false
    @State private var deleteError: String?

    private var base: String? { AccountAPI.normalized(model.host) }

    var body: some View {
        NavigationView {
            Form {
                Section(header: Text("Account")) {
                    if let email = model.accountEmail {
                        Text(email)
                    } else if model.connected {
                        // Connected with a code from the web: it syncs, but no account is signed in here.
                        Text("Connected with a code, not an account").foregroundColor(.secondary)
                    } else {
                        Text("Not signed in").foregroundColor(.secondary)
                    }
                    if let host = base?.replacingOccurrences(of: "https://", with: "") {
                        Text("Server: \(host)").font(.footnote).foregroundColor(.secondary)
                    }
                    if model.accountEmail != nil || model.connected {
                        Button("Sign out", role: .destructive) { confirmSignOut = true }.disabled(model.busy)
                    }
                }
                if base != nil, model.accountEmail != nil {
                    ForEach(WearableService.allCases) { s in card(s) }
                    Section(footer: Text("Permanently deletes your PHRAME account and the health data stored with it. This cannot be undone.")) {
                        Button("Delete account", role: .destructive) { confirmDelete = true }
                            .disabled(model.busy)
                        if let deleteError { Text(deleteError).font(.footnote).foregroundColor(.red) }
                    }
                } else {
                    if model.connected {
                        Section(footer: Text("This phone sends its Health data with a code made on the web Wearables tab, which is why it syncs. To connect Garmin, Oura or WHOOP here, or to delete your account from the app, sign in with an account.")) {
                            Button("Sign in with an account") { model.restartOnboarding() }
                        }
                    } else {
                        Section {
                            Text("Sign in with an account on the Sync tab to connect Garmin, Oura or WHOOP.")
                                .font(.footnote).foregroundColor(.secondary)
                        }
                    }
                }
            }
            .navigationTitle("Settings")
            .confirmationDialog("Sign out? This phone stops sending Health data until you sign in again. Data already sent stays in your record.",
                                isPresented: $confirmSignOut, titleVisibility: .visible) {
                Button("Sign out", role: .destructive) { model.disconnect() }
                Button("Cancel", role: .cancel) {}
            }
            .confirmationDialog("Delete your account and all its data? This cannot be undone.",
                                isPresented: $confirmDelete, titleVisibility: .visible) {
                Button("Delete account", role: .destructive) {
                    Task { deleteError = await model.deleteAccount() }
                }
                Button("Cancel", role: .cancel) {}
            }
            .task { if let b = base, model.accountEmail != nil { await accounts.refresh(base: b) } }
            .sheet(isPresented: $accounts.historyOpen) {
                if let b = base { GarminHistorySheet(accounts: accounts, base: b) }
            }
            .sheet(isPresented: Binding(get: { accounts.consent != nil }, set: { if !$0 { accounts.consent = nil } })) {
                if let c = accounts.consent, let b = base {
                    NavigationView {
                        ConnectWebView(url: c.url, base: b, service: c.service) { outcome in
                            Task { await accounts.finished(outcome, c.service, base: b) }
                        }
                        .navigationTitle("Connect \(c.service.name)").navigationBarTitleDisplayMode(.inline)
                        .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { accounts.consent = nil } } }
                    }
                }
            }
        }
    }

    @ViewBuilder private func card(_ s: WearableService) -> some View {
        let st = accounts.status[s] ?? ConnectionStatus()
        let busy = accounts.busy.contains(s)
        Section(header: Text(s.name), footer: Text(s.blurb)) {
            if !st.configured {
                Text("\(s.name) is not set up on this server.").foregroundColor(.secondary)
            } else if st.connected {
                Label("Connected", systemImage: "checkmark.circle.fill").foregroundColor(.green)
                Text(st.lastSyncAt.map { "Last sync \($0)" } ?? "Nothing has been received yet.")
                    .font(.footnote).foregroundColor(.secondary)
                if s.hasSync, let b = base { Button("Sync now") { Task { await accounts.sync(s, base: b) } }.disabled(busy) }
                // Garmin sends only new days by itself; past days are read with the patient's own key.
                if !s.hasSync, let b = base { Button("Full sync") { Task { await accounts.openHistory(base: b) } }.disabled(busy) }
                Button("Disconnect", role: .destructive) { confirm = s }.disabled(busy)
                    .confirmationDialog("Disconnect your \(s.name) account? Data already received stays in your record.",
                                        isPresented: Binding(get: { confirm == s }, set: { if !$0 { confirm = nil } }),
                                        titleVisibility: .visible) {
                        Button("Disconnect", role: .destructive) { if let b = base { Task { await accounts.disconnect(s, base: b) } } }
                        Button("Cancel", role: .cancel) {}
                    }
            } else {
                Button("Connect \(s.name)") { if let b = base { Task { await accounts.connect(s, base: b) } } }.disabled(busy)
            }
            if busy { ProgressView() }
            if let m = accounts.message[s] { Text(m).font(.footnote) }
        }
    }
}

/// Past Garmin days: read through the patient's own Garmin Connect Personal API key, as Promop's website does.
struct GarminHistorySheet: View {
    @ObservedObject var accounts: ConnectedAccountsModel
    let base: String
    @State private var apiKey = ""
    @State private var remember = false
    @State private var days = 90

    var body: some View {
        NavigationView {
            Form {
                Section(footer: Text("Garmin sends only new readings by itself. To bring in past days, Promop reads them from Garmin Connect with your own Personal API key, the same key Promop's website asks for. Create it in Garmin Connect on the web: Settings, Account, Personal API Token.")) {
                    if accounts.garminKey?.saved == true {
                        Text("A key is saved on Promop (encrypted). Leave the box empty to use it.").font(.footnote)
                        Button("Forget the saved key", role: .destructive) { Task { await accounts.forgetKey(base: base) } }
                    }
                    SecureField("Garmin Connect Personal API key", text: $apiKey)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    if accounts.garminKey?.canSave == true, !apiKey.isEmpty {
                        Toggle("Remember this key on Promop (stored encrypted)", isOn: $remember)
                    }
                    Picker("Days", selection: $days) {
                        Text("7 days").tag(7); Text("30 days").tag(30); Text("90 days").tag(90)
                    }.pickerStyle(.segmented)
                }
            }
            .navigationTitle("Full Garmin sync").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { accounts.historyOpen = false } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Sync") {
                        let key = apiKey, keep = remember && !apiKey.isEmpty, d = days
                        Task { await accounts.syncHistory(apiKey: key, remember: keep, days: d, base: base) }
                    }.disabled(apiKey.isEmpty && accounts.garminKey?.saved != true)
                }
            }
        }
    }
}

/// Promop's consent flow in a web view that carries this app's session cookie: Promop finishes
/// the connection only for the browser that holds the session, then sends it back to `/?garmin=…`.
struct ConnectWebView: UIViewRepresentable {
    let url: URL
    let base: String
    let service: WearableService
    let done: (ConnectOutcome) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> WKWebView {
        let web = WKWebView(frame: .zero)
        web.navigationDelegate = context.coordinator
        let store = web.configuration.websiteDataStore.httpCookieStore
        let cookies = HTTPCookieStorage.shared.cookies(for: URL(string: base)!) ?? []
        let group = DispatchGroup()
        for c in cookies { group.enter(); store.setCookie(c) { group.leave() } }
        group.notify(queue: .main) { web.load(URLRequest(url: url)) }
        return web
    }

    func updateUIView(_ web: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate {
        let parent: ConnectWebView
        private var finished = false
        init(_ p: ConnectWebView) { parent = p }
        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            if !finished, let u = action.request.url,
               let outcome = ConnectOutcome.parse(u, base: parent.base, service: parent.service) {
                finished = true
                decisionHandler(.cancel)
                parent.done(outcome)
                return
            }
            decisionHandler(.allow)
        }
    }
}
