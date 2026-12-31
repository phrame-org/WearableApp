import Combine
import Foundation

/// The member's choice about the AI-written summaries and workout tips, as `sdk/users/<id>/ai-consent/`
/// answers it. Off until the member turns it on: while not granted, Promop sends nothing to Anthropic.
struct AIConsent: Equatable {
    /// Whether this server can write them at all.
    let available: Bool
    let granted: Bool
}

/// One read of the choice.
enum AIConsentRead: Equatable {
    case answered(AIConsent)
    /// An older server without the route (404): there is no switch, and nothing is asked for.
    case unsupported
    /// No usable answer (no network, a refusal, a body that cannot be read): what was known stays.
    case failed

    static func from(_ data: Data, _ code: Int) -> AIConsentRead {
        if code == 404 { return .unsupported }
        guard code == 200, let j = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let available = j["available"] as? Bool, let granted = j["granted"] as? Bool else { return .failed }
        return .answered(AIConsent(available: available, granted: granted))
    }
}

/// The choice as the screens see it, shared by Settings and Wearables. Summaries and tips are asked
/// for and shown only while `granted` is true, so not knowing counts as off.
@MainActor
final class AIConsentModel: ObservableObject {
    @Published private(set) var consent: AIConsent?
    @Published private(set) var saving = false
    @Published private(set) var error: String?

    var available: Bool { consent?.available == true }
    var granted: Bool { available && consent?.granted == true }

    private let account: () -> String?
    private let read: () async -> AIConsentRead
    private let write: (Bool) async throws -> AIConsent
    /// Whose choice `consent` is.
    private var owner: String?
    /// Counts the member's own changes, so a read that began before one is dropped.
    private var changes = 0

    /// - account: the record signed in right now, nil when there is none.
    init(account: @escaping () -> String?,
         read: @escaping () async -> AIConsentRead,
         write: @escaping (Bool) async throws -> AIConsent) {
        self.account = account
        self.read = read
        self.write = write
    }

    func refresh() async {
        let who = account()
        if who != owner { reset(); owner = who }
        guard who != nil, !saving else { return }
        let before = changes
        let answer = await read()
        guard account() == who, owner == who, changes == before else { return }
        switch answer {
        case .answered(let c): consent = c
        case .unsupported: consent = nil
        case .failed: break
        }
    }

    /// Saves the choice. Off takes effect at once, before Promop answers; on only when Promop has
    /// saved it. A save that fails puts back what was there and says so.
    func set(_ granted: Bool) async {
        guard available, !saving else { return }
        let who = account()
        let before = consent
        saving = true; error = nil; changes += 1
        defer { saving = false }
        if !granted { consent = AIConsent(available: true, granted: false) }
        do {
            let saved = try await write(granted)
            if account() == who, owner == who { consent = saved }
        } catch {
            guard account() == who, owner == who else { return }
            consent = before
            self.error = "Your choice was not saved. Check your connection and try again."
        }
    }

    /// Signed out, or another account: nothing known carries over.
    func reset() {
        consent = nil; error = nil; owner = nil
        changes += 1
    }
}

/// What the member reads before turning the feature on. It states what Promop's
/// `wearable_section_summary` and `workout_insights` services send; change it with them,
/// with docs/privacy-policy.md and with the Android app's copy (`AiConsent.kt`).
enum AIDisclosure {
    static let title = "AI summaries and workout tips"
    static let privacyPolicy = URL(string: "https://github.com/phrame-org/WearableApp/blob/main/docs/privacy-policy.md")!
    static let intro = "If you turn this on, Promop, the server that holds your record, sends the figures below to Anthropic, whose AI model Claude writes a short summary and suggestions for each Wearables section, and tips about your workouts."
    static let sent = [
        "Your 30-day figures in each section: activity and energy; sleep; body, such as weight, BMI and body fat; heart and breathing, such as heart rate, blood pressure and oxygen levels; and walking.",
        "For those figures, the values of your newest three days with data and how many days ago each was, and how the last 7 days compare with the days before.",
        "Your workouts of the last 30 days, added up by week and by type of activity (such as Running): numbers of workouts and days, minutes, distance and heart rates.",
        "Up to 12 workouts from the last three days: how many days ago, the time of day (such as morning), type of activity, minutes, distance, heart rates and active energy.",
        "With the workouts: your resting heart rate, heart rate variability and sleep duration.",
    ]
    static let notSent = "Not sent: your name, email address, account or record number, dates, diagnoses, device names, or the titles of your workouts."
    static let instructions = "Each request also carries instructions, the same for everyone, saying that many people who use this record are living with cancer or are in treatment. Your own diagnosis is not sent."
    static let why = "The figures are used only to write these summaries and tips. Anthropic processes them on PHRAME's behalf and does not use them to train its models. What it writes can be wrong and is not medical advice. You can turn this off at any time."
}
