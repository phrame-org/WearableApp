import SwiftUI

struct ContentView: View {
    @EnvironmentObject var model: SyncModel

    var body: some View {
        if model.onboarded { tabs } else { OnboardingView() }
    }

    private var tabs: some View {
        TabView {
            SyncView()
                .tabItem { Label("Sync", systemImage: "arrow.triangle.2.circlepath") }
            WearablesView()
                .tabItem { Label("Wearables", systemImage: "waveform.path.ecg") }
            SettingsView()
                .tabItem { Label("Settings", systemImage: "gearshape") }
        }
    }
}

struct SyncView: View {
    @EnvironmentObject var model: SyncModel
    @StateObject private var inventory = Inventory()
    @State private var confirmResend = false

    var body: some View {
        NavigationView {
            Form {
                if model.connected {
                    Section(footer: Text("New data is sent in the background when iOS allows it, usually within a few hours while the phone is in use. iOS does not promise a time, cannot read Health data while the phone is locked, and stops waking the app if you swipe it away in the app switcher. Opening the app always sends what is new.")) {
                        Label("Connected to Promop", systemImage: "checkmark.circle.fill").foregroundColor(.green)
                        Text([model.accountEmail, AccountAPI.normalized(model.host)?.replacingOccurrences(of: "https://", with: "")]
                            .compactMap { $0 }.joined(separator: " · "))
                            .font(.footnote).foregroundColor(.secondary)
                        if !model.progress.isEmpty { Text(model.progress).font(.footnote) }
                        if let sent = model.lastSent {
                            Text("Data last sent \(sent.formatted(date: .abbreviated, time: .shortened)).").font(.footnote)
                        } else {
                            Text("No data has been sent from this phone yet.").font(.footnote)
                        }
                        if model.stale {
                            Label("Nothing has been sent for more than 24 hours. Unlock your phone, keep this app open and tap Sync now.",
                                  systemImage: "exclamationmark.triangle.fill")
                                .font(.footnote).foregroundColor(.orange)
                        }
                        Button("Sync now") { model.syncNow() }
                    }
                    Section(footer: Text("Use this when Promop is missing data that the Health app on this phone shows. It sends the last 30 days again; nothing is counted twice. It can take several minutes: keep the phone unlocked and the app open.")) {
                        Button("Send everything again") { confirmResend = true }
                            .confirmationDialog("Send the last 30 days of Health data to Promop again?",
                                                isPresented: $confirmResend, titleVisibility: .visible) {
                                Button("Send everything again") { model.resendAll() }
                                Button("Cancel", role: .cancel) {}
                            }
                    }
                    Section { Button("Disconnect", role: .destructive) { model.disconnect() } }
                } else if model.accountEmail != nil {
                    Section(footer: Text("Your account is signed in, so the Wearables tab shows your Promop record (Garmin, Oura, WHOOP). Connect Apple Health below if you also want to send data from this iPhone or an Apple Watch.")) {
                        Text([model.accountEmail, AccountAPI.normalized(model.host)?.replacingOccurrences(of: "https://", with: "")]
                            .compactMap { $0 }.joined(separator: " · "))
                            .font(.footnote).foregroundColor(.secondary)
                        Button(model.busy ? "Connecting…" : "Connect Apple Health") {
                            Task {
                                if let message = await model.connectThisPhone() { model.status = message }
                            }
                        }
                        .disabled(model.busy)
                    }
                    Section { Button("Sign out", role: .destructive) { model.disconnect() } }
                } else {
                    Section(footer: Text("Sign in or create an account, and pick your wearable.")) {
                        Button("Set up with an account") { model.restartOnboarding() }
                    }
                    Section(header: Text("Promop address")) {
                        TextField("https://…", text: $model.host)
                            .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                    }
                }
                Section(header: Text("What this phone's Health app holds"),
                        footer: Text("Looks at the last 30 days on this phone only. Nothing is sent.")) {
                    Button(inventory.running ? "Checking…" : "Check Health data") { Task { await inventory.run() } }
                        .disabled(inventory.running)
                    ForEach(inventory.rows) { r in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(r.label).font(.subheadline)
                            Text("\(r.count >= Inventory.cap ? "\(Inventory.cap)+" : "\(r.count)") samples · \(r.sources.joined(separator: ", "))")
                                .font(.caption).foregroundColor(.secondary)
                        }
                    }
                    if !inventory.rows.isEmpty {
                        Button("Copy report") { UIPasteboard.general.string = inventory.report }
                    }
                }
                if !model.status.isEmpty { Section { Text(model.status).font(.footnote) } }
                if !model.log.isEmpty {
                    Section(header: Text("SDK log")) {
                        ForEach(Array(model.log.enumerated()), id: \.offset) { _, line in
                            Text(line).font(.system(size: 10, design: .monospaced))
                        }
                    }
                }
            }
            .navigationTitle("PHRAME")
        }
    }
}
