import SwiftUI

/// First run: which Promop server, an account on it (new or existing, either way with a
/// patient record), then the wearable the member has and what it needs.
struct OnboardingView: View {
    @EnvironmentObject var model: SyncModel
    @StateObject private var accounts = ConnectedAccountsModel()

    enum Step { case server, account, device, apple, other(Wearable) }
    enum Wearable: String, CaseIterable, Identifiable {
        case apple = "Apple Watch or iPhone (Apple Health)"
        case garmin = "Garmin"
        case oura = "Oura Ring"
        case whoop = "WHOOP"
        case none = "I don't have one yet"
        var id: String { rawValue }
        var icon: String {
            switch self {
            case .apple: return "applewatch"
            case .garmin: return "figure.run"
            case .oura: return "circle.dotted"
            case .whoop: return "waveform.path.ecg"
            case .none: return "questionmark.circle"
            }
        }
        var provider: String { String(rawValue.split(separator: " ").first ?? "") }
    }

    @State private var step: Step = .server
    @State private var org: Organization?
    @State private var orgs: [Organization] = []
    @State private var creating = true
    @State private var email = ""
    @State private var password = ""
    @State private var confirm = ""
    @State private var givenName = ""
    @State private var familyName = ""
    @State private var working = false
    @State private var error = ""
    @State private var notice = ""

    var body: some View {
        NavigationView {
            Form {
                switch step {
                case .server: serverStep
                case .account: accountStep
                case .device: deviceStep
                case .apple: appleStep
                case .other(let w): otherStep(w)
                }
                if !error.isEmpty { Section { Text(error).font(.footnote).foregroundColor(.red) } }
                if !notice.isEmpty { Section { Text(notice).font(.footnote) } }
            }
            .navigationTitle("Welcome to PHRAME")
            .disabled(working)
            .overlay { if working { ProgressView().controlSize(.large) } }
        }
        .navigationViewStyle(.stack)
        // Garmin, Oura and WHOOP finish on the provider's own page, shown here: no browser, no website.
        .sheet(isPresented: Binding(get: { accounts.consent != nil }, set: { if !$0 { accounts.consent = nil } })) {
            if let c = accounts.consent, let b = AccountAPI.normalized(model.host) {
                NavigationView {
                    ConnectWebView(url: c.url, base: b, service: c.service) { outcome in
                        Task {
                            await accounts.finished(outcome, c.service, base: b)
                            // Oura and WHOOP read their days when asked: do it now so the first screen has data.
                            if outcome == .connected, c.service.hasSync { await accounts.sync(c.service, base: b) }
                        }
                    }
                    .navigationTitle("Connect \(c.service.name)").navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { accounts.consent = nil } } }
                }
            }
        }
    }

    private func service(for w: Wearable) -> WearableService? {
        switch w {
        case .garmin: return .garmin
        case .oura: return .oura
        case .whoop: return .whoop
        default: return nil
        }
    }

    private func go(_ s: Step) { error = ""; notice = ""; step = s }

    // MARK: 1. Server

    private var serverStep: some View {
        Group {
            Section(header: Text("Promop server"),
                    footer: Text("Most people use the default. If your clinic or study runs its own Promop, enter its address.")) {
                TextField(AccountAPI.defaultHost, text: $model.host)
                    .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                if AccountAPI.normalized(model.host) != AccountAPI.defaultHost {
                    Button("Use promop.phrame.org") { model.host = AccountAPI.defaultHost }
                }
            }
            Section {
                Button("Continue") { Task { await chooseServer() } }
                    .disabled(AccountAPI.normalized(model.host) == nil)
            }
        }
    }

    private func chooseServer() async {
        guard let base = AccountAPI.normalized(model.host) else { return }
        working = true; error = ""; defer { working = false }
        do {
            let found = try await AccountAPI.organizations(base)
            model.host = base
            UserDefaults.standard.set(base, forKey: SyncEngine.hostKey)
            orgs = found
            org = found.first
            go(.account)
        } catch { self.error = error.localizedDescription }
    }

    // MARK: 2. Account

    private var accountStep: some View {
        Group {
            Section(footer: Text("on \(AccountAPI.normalized(model.host) ?? model.host)")) {
                Picker("", selection: $creating) {
                    Text("New account").tag(true)
                    Text("I have an account").tag(false)
                }
                .pickerStyle(.segmented)
                .onChange(of: creating) { _, _ in error = ""; notice = "" }
            }
            Section(footer: Text(creating
                ? "Creating an account also creates your patient record on this server."
                : "If your account does not have a patient record yet, one is created now.")) {
                if creating {
                    TextField("First name", text: $givenName).textContentType(.givenName)
                    TextField("Last name", text: $familyName).textContentType(.familyName)
                }
                TextField("Email", text: $email)
                    .keyboardType(.emailAddress).textContentType(.username)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("Password", text: $password)
                    .textContentType(creating ? .newPassword : .password)
                if creating {
                    SecureField("Confirm password", text: $confirm)
                        .textContentType(.newPassword)
                    if !confirm.isEmpty && confirm != password {
                        Text("Passwords do not match").font(.footnote).foregroundColor(.red)
                    }
                }
                if creating && orgs.count > 1 {
                    Picker("Organization", selection: $org) {
                        ForEach(orgs) { Text($0.name).tag(Optional($0)) }
                    }
                }
            }
            Section {
                Button(creating ? "Create account" : "Sign in") { Task { await submitAccount() } }
                    .disabled(email.isEmpty || password.isEmpty || (creating && confirm != password))
                if !creating {
                    Button("Forgot password?") { Task { await forgotPassword() } }
                        .disabled(email.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                Button("Change server") { go(.server) }.foregroundColor(.secondary)
            }
        }
    }

    private func forgotPassword() async {
        guard let base = AccountAPI.normalized(model.host) else { return }
        let mail = email.trimmingCharacters(in: .whitespaces).lowercased()
        working = true; error = ""; notice = ""; defer { working = false }
        do {
            try await AccountAPI.requestPasswordReset(base: base, email: mail)
            notice = "If an account exists for \(mail), Promop has emailed a link. Open it to choose a new password, then sign in here."
        } catch { self.error = error.localizedDescription }
    }

    private func submitAccount() async {
        guard let base = AccountAPI.normalized(model.host) else { return }
        working = true; error = ""; notice = ""; defer { working = false }
        let mail = email.trimmingCharacters(in: .whitespaces).lowercased()
        if creating {
            guard let org else { error = "This server is not accepting new accounts. Ask the organization for an invitation."; return }
            do {
                let outcome = try await AccountAPI.signUp(base: base, org: org, email: mail, password: password,
                                                          givenName: givenName, familyName: familyName)
                if outcome == .verifyEmail {
                    creating = false
                    notice = "Account created. We emailed \(mail): open the link in it, then sign in here."
                    return
                }
            } catch { self.error = error.localizedDescription; return }
        }
        if let message = await model.signIn(email: mail, password: password) { error = message; return }
        password = ""; confirm = ""
        go(.device)
    }

    // MARK: 3. Device

    private var deviceStep: some View {
        Group {
            Section(header: Text("Which wearable do you have?"),
                    footer: Text("You can connect more than one later.")) {
                ForEach(Wearable.allCases) { w in
                    Button {
                        switch w {
                        case .apple: go(.apple)
                        case .none: Task { await finishWithoutApple() }
                        default: go(.other(w))
                        }
                    } label: { Label(w.rawValue, systemImage: w.icon) }
                }
            }
        }
    }

    // MARK: 4. Apple

    private var appleStep: some View {
        Group {
            Section(header: Text("Apple Health"),
                    footer: Text("Promop asks iOS for read access to your Health data: activity, sleep, heart, body measurements and more. You choose what to share on the next screen. Apple Watch data reaches Promop through the Health app on this iPhone. Keep this app in the app switcher, and open it when it asks, so data keeps flowing.")) {
                Label("Signed in as \(model.accountEmail ?? "you")", systemImage: "person.crop.circle.badge.checkmark")
                Button("Continue") { Task { await connectApple() } }
            }
            // Continue leads to the system's permission sheet, with no other way offered past this text
            // (App Review 5.1.1(iv)). Only when connecting failed is there a way back.
            if !error.isEmpty { Section { Button("Back") { go(.device) }.foregroundColor(.secondary) } }
        }
    }

    private func connectApple() async {
        working = true; error = ""; defer { working = false }
        if let message = await model.connectThisPhone() { error = message; return }
        model.finishOnboarding()
    }

    /// Garmin, Oura, WHOOP or "no wearable yet": still redeem a record token so the Wearables tab
    /// shows Promop's tabbed analytics instead of falling back to on-device Apple Health.
    private func finishWithoutApple() async {
        working = true; error = ""; defer { working = false }
        _ = await model.ensureRecordToken()
        model.finishOnboarding()
    }

    // MARK: 5. Garmin, Oura, WHOOP

    private func otherStep(_ w: Wearable) -> some View {
        let s = service(for: w)
        let base = AccountAPI.normalized(model.host)
        let st = s.flatMap { accounts.status[$0] } ?? ConnectionStatus()
        let busy = s.map { accounts.busy.contains($0) } ?? false
        return Group {
            Section(header: Text(w.rawValue),
                    footer: Text("You sign in to your \(w.provider) account and approve sharing on \(w.provider)'s own page, shown right here in the app. You need your \(w.provider) email and password. This takes a minute and has to be done once; your data then keeps arriving by itself.")) {
                if let s, let base {
                    if !st.configured {
                        Text("\(s.name) is not set up on this server.").foregroundColor(.secondary)
                    } else if st.connected {
                        Label("\(s.name) is connected", systemImage: "checkmark.circle.fill").foregroundColor(.green)
                    } else {
                        Button("Connect \(s.name)") { Task { await accounts.connect(s, base: base) } }.disabled(busy)
                    }
                    if busy { ProgressView() }
                    if let m = accounts.message[s] { Text(m).font(.footnote) }
                }
            }
            Section(footer: Text("If you also wear an Apple Watch, or just carry this iPhone, you can add Apple Health too.")) {
                Button("Also connect Apple Health") { go(.apple) }
                Button("Done") { Task { await finishWithoutApple() } }
                Button("Back") { go(.device) }.foregroundColor(.secondary)
            }
        }
        .task { if let base { await accounts.refresh(base: base) } }
    }
}
