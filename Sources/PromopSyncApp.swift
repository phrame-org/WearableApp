import SwiftUI
import OpenWearablesHealthSDK

final class AppDelegate: NSObject, UIApplicationDelegate {
    // iOS can launch the app in the background (new Health data, a background task) without
    // creating a window, so sync is set up here and not when the first view appears. The
    // background task handlers must also be registered before this returns.
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        SyncEngine.shared.start()
        return true
    }

    // Required so the SDK's background uploads can finish while the app is asleep.
    func application(_ application: UIApplication,
                     handleEventsForBackgroundURLSession identifier: String,
                     completionHandler: @escaping () -> Void) {
        OpenWearablesHealthSDK.setBackgroundCompletionHandler(completionHandler)
    }
}

@main
struct PromopSyncApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @StateObject private var model = SyncModel()
    @StateObject private var ai = AIConsentModel(
        account: { PromopAPI.userId.map { "\(PromopSyncApp.host)|\($0)" } },
        read: { await PromopAPI.aiConsent(host: PromopSyncApp.host) },
        write: { try await PromopAPI.setAIConsent(host: PromopSyncApp.host, granted: $0) })
    @Environment(\.scenePhase) private var scenePhase

    /// The server the phone's token belongs to.
    nonisolated private static var host: String {
        UserDefaults.standard.string(forKey: SyncEngine.hostKey) ?? AccountAPI.defaultHost
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(model)
                .environmentObject(ai)
                // Signed out: one account's choice never carries over to the next.
                .onChange(of: model.onboarded) { _, onboarded in if !onboarded { ai.reset() } }
        }
            .onChange(of: scenePhase) { _, phase in
                switch phase {
                case .active: model.cameToFront()
                case .background: SyncEngine.shared.scheduleTask()
                default: break
                }
            }
    }
}
