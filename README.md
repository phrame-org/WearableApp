# Promop Sync (iOS)

Thin SwiftUI app: redeem a code from Promop's Wearables tab, then let the
Open Wearables iOS SDK read HealthKit and post to `<host>/api/v1/`.
Promop serves the SDK's routes itself; see promop (phrame-org/promop) AGENTS.md, "Phone Sync through the Open Wearables SDK".

## Build
1. Install Xcode (App Store), then `sudo xcode-select -s /Applications/Xcode.app`.
2. `brew install xcodegen && xcodegen` -> PromopSync.xcodeproj
3. Open it, Signing & Capabilities: pick your team (set DEVELOPMENT_TEAM in project.yml to persist).
4. Plug in an iPhone, Run. HealthKit sync needs a real device.
5. In Promop: Wearables tab -> make a code -> enter host + code in the app.

The SDK's exact API (Swift names, HealthDataType cases) was taken from its docs
and has not been compiled yet; fix any renamed cases on first build.
