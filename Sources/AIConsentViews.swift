import SwiftUI

/// The switch for the AI-written summaries and workout tips. Turning it on shows what will be sent
/// and needs a confirmation; turning it off takes effect at once.
struct AIConsentSection: View {
    @EnvironmentObject var ai: AIConsentModel
    @State private var confirming = false

    var body: some View {
        Section(header: Text("AI features"),
                footer: Text("Written by Claude, an AI model from Anthropic. Off unless you turn it on.")) {
            Toggle(AIDisclosure.title, isOn: Binding(
                get: { ai.granted },
                set: { on in
                    if on { confirming = true } else { Task { await ai.set(false) } }
                }))
                .disabled(ai.saving)
                .sheet(isPresented: $confirming) {
                    AIDisclosureView { Task { await ai.set(true) } }
                }
            Link("Privacy policy", destination: AIDisclosure.privacyPolicy)
            if ai.saving { ProgressView() }
            if let error = ai.error { Text(error).font(.footnote).foregroundColor(.red) }
        }
    }
}

private struct AIDisclosureView: View {
    let confirm: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationView {
            Form {
                Section { Text(AIDisclosure.intro) }
                Section(header: Text("What is sent to Anthropic")) {
                    ForEach(AIDisclosure.sent, id: \.self) { Text($0).font(.subheadline) }
                    Text(AIDisclosure.notSent).font(.subheadline)
                    Text(AIDisclosure.instructions).font(.subheadline)
                }
                Section {
                    Text(AIDisclosure.why).font(.subheadline)
                    Link("Privacy policy", destination: AIDisclosure.privacyPolicy)
                }
                Section {
                    Button("Turn on") { confirm(); dismiss() }
                }
            }
            .navigationTitle(AIDisclosure.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
        }
    }
}

/// The switch on its own, opened from the Wearables tab.
struct AIConsentSheet: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationView {
            Form { AIConsentSection() }
                .navigationTitle("AI features")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
    }
}
