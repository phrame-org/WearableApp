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
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup { ContentView().environmentObject(model) }
            .onChange(of: scenePhase) { _, phase in
                switch phase {
                case .active: model.cameToFront()
                case .background: SyncEngine.shared.scheduleTask()
                default: break
                }
            }
    }
}
