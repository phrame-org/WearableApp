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

## Signing is required
The SDK keeps its tokens only in the Keychain. An unsigned build
(`CODE_SIGNING_ALLOWED=NO`) makes every Keychain write fail with -34018, the SDK
then reports "not signed in", and sync never starts, even though the server shows
the phone as connected. Build from Xcode (or without that flag) so the app is signed.
The app now says so on screen, and shows the SDK's own log lines under the status.

## Install on an iPhone
1. Xcode > Settings > Accounts: add your Apple ID (a free personal team works for your own phone; apps expire after 7 days).
2. iPhone: Settings > Privacy & Security > Developer Mode > On (restarts the phone).
3. Plug the iPhone in, unlock it, tap Trust.
4. `scripts/install-on-device.sh <TEAM_ID>`
5. First launch: Settings > General > VPN & Device Management > trust your developer certificate.
Sharing with other people needs the paid Apple Developer Program (TestFlight).

## TestFlight (no iPhone needed to upload; testers need one)
1. Join the Apple Developer Program ($99/yr): developer.apple.com/programs.
2. Xcode > Settings > Accounts: add that Apple ID.
3. developer.apple.com > Certificates, Identifiers & Profiles > Identifiers: register App ID
   `org.cancerbot.promopsync` with the HealthKit capability (and "HealthKit Background Delivery").
   Change `bundleIdPrefix` / `PRODUCT_BUNDLE_IDENTIFIER` in `project.yml` first if you want another id.
4. appstoreconnect.apple.com > Apps > + New App: iOS, name "Promop Sync", that bundle id.
5. `scripts/testflight.sh <TEAM_ID>` archives and uploads (build number defaults to a timestamp).
6. App Store Connect > TestFlight: wait for processing, answer the encryption question if asked
   (the app declares none), then add testers. Internal testers (up to 100 people on your team) need
   no Apple review; external testers need a short beta review and a privacy policy URL.
7. Testers install the TestFlight app, accept the invite, open Promop Sync, and enter the code
   from promop's Wearables tab.
Because the app reads health data, Apple's review will want the Health usage text and a privacy
policy that says what is shared and with whom.
