import SwiftUI
import OpenWearablesHealthSDK

final class AppDelegate: NSObject, UIApplicationDelegate {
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
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup { ContentView().environmentObject(model) }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active { Task { await model.sendExerciseTime() } }
            }
    }
}
