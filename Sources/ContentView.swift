import SwiftUI

struct ContentView: View {
    @EnvironmentObject var model: SyncModel

    var body: some View {
        NavigationView {
            Form {
                if model.connected {
                    Section { Label("Connected to Promop", systemImage: "checkmark.circle.fill").foregroundColor(.green) }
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
