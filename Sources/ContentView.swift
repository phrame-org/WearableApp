import SwiftUI

struct ContentView: View {
    var body: some View {
        TabView {
            SyncView()
                .tabItem { Label("Sync", systemImage: "arrow.triangle.2.circlepath") }
            WearablesView()
                .tabItem { Label("Wearables", systemImage: "waveform.path.ecg") }
        }
    }
}

struct SyncView: View {
    @EnvironmentObject var model: SyncModel
    @StateObject private var inventory = Inventory()

    var body: some View {
        NavigationView {
            Form {
                if model.connected {
                    Section { Label("Connected to Promop", systemImage: "checkmark.circle.fill").foregroundColor(.green)
                        if !model.progress.isEmpty { Text(model.progress).font(.footnote) } }
                    Section { Button("Disconnect", role: .destructive) { model.disconnect() } }
                } else {
                    Section(header: Text("Promop address")) {
                        TextField("https://…", text: $model.host)
                            .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                    }
                    Section(header: Text("Code"), footer: Text("Make a code on the Wearables tab in Promop. It works once and expires in 15 minutes.")) {
                        TextField("8-character code", text: $model.code)
                            .textInputAutocapitalization(.characters).autocorrectionDisabled()
                    }
                    Section {
                        Button(model.busy ? "Connecting…" : "Connect") { Task { await model.connect() } }
                            .disabled(model.busy || model.code.count < 8)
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
            .navigationTitle("Promop Sync")
        }
    }
}
