# PHRAME (iOS), repo WearableApp

Thin SwiftUI app: redeem a code from Promop's Wearables tab, then let the
Open Wearables iOS SDK read HealthKit and post to `<host>/api/v1/`.
Promop serves the SDK's routes itself; see promop (phrame-org/promop) AGENTS.md, "Phone Sync through the Open Wearables SDK".

## Build
1. Install Xcode (App Store), then `sudo xcode-select -s /Applications/Xcode.app`.
2. `brew install xcodegen && xcodegen` -> PromopSync.xcodeproj
3. Open it, Signing & Capabilities: pick your team (set DEVELOPMENT_TEAM in project.yml to persist).
4. Plug in an iPhone, Run. HealthKit sync needs a real device.
5. First launch walks through onboarding: pick the server (default `https://promop.phrame.org`, or any
   other Promop address), create an account or sign in (either way Promop makes sure a patient record
   exists), then choose the wearable. Apple Health connects straight away; Garmin, Oura and WHOOP are
   connected right there in the app, on the provider's own sign-in page, with no trip to the website.
   The older route still works: Sync tab -> enter host + a code made on the Wearables tab.

## Android (`android/`)
A Kotlin / Jetpack Compose app that does the same onboarding (server, account, wearable) and shows
the same Wearables tiles plus Promop's written recommendations. Garmin, Oura and WHOOP are connected in
the app (during onboarding or in Settings), and Health Connect is set up there too. The calls both apps
make are listed in [docs/api.md](docs/api.md).

    cd android && gradle test assembleDebug      # APK in app/build/outputs/apk/debug/

Open `android/` in Android Studio to run it on a phone.

## Background sync: what happens and what iOS promises

The aim is that a patient's Apple Health values reach Promop at least once a day without
the app being opened. The app does what iOS allows towards that; iOS does not let any app
guarantee it.

How it works (`Sources/SyncEngine.swift`):
- **At every process launch**, with or without a window, the app configures the SDK. iOS
  launches the app in the background when new Health data is written or a background task
  is due; the SDK then restores its HealthKit observers and background tasks and uploads.
- **HealthKit background delivery** is the main route. The SDK observes every tracked type
  and the app observes Apple Exercise Time (which the SDK cannot send). iOS wakes the app
  when new samples arrive, for most types about once an hour at most.
- **Background tasks** are a safety net: the SDK's refresh and processing tasks, and the
  app's own processing task (`org.phrame.promopsync.task.sync`, asked for every 4 hours),
  which starts sync again and sends exercise time.
- **Every time the app is opened** (and on "Sync now") it sets the tracked types again and
  restarts background sync, which uploads what is new. So a sync that stopped for any reason
  recovers the next time the app runs. This is skipped while a sync is already running and
  runs at most once every 5 minutes.
- **A local notification** appears a day after the last successful upload, asking the patient
  to open the app. Every upload pushes it back. Permission is asked once a phone is connected.
- The Sync tab shows when data was last sent and warns after 24 hours without an upload.

What iOS does not guarantee:
- **No timing.** iOS decides if and when a backgrounded app runs, from battery, network,
  Low Power Mode, Background App Refresh and how often the app is used. Hourly is typical for
  an app in regular use; a day without any wake-up is possible.
- **Nothing while the phone is locked.** Health data is encrypted then. A wake-up on a locked
  phone (common overnight, on the charger) reads nothing; the upload happens after the next
  unlock, when iOS next wakes the app.
- **Nothing after a force-quit.** If the patient swipes the app away in the app switcher, iOS
  stops waking it (no HealthKit delivery, no background tasks) until they open it again. Only
  the notification still reaches them.
- **Nothing if Background App Refresh is off** for the app (Settings > General > Background
  App Refresh), and little in Low Power Mode.
- After a phone restart nothing runs until the first unlock.

So tell patients: leave the app in the app switcher, and open it when the notification asks.

Not testable in the simulator: HealthKit background delivery and background tasks need a real,
signed build on a phone. To check on a device:
1. Connect with a code. The Sync tab shows "Data last sent" once the first upload finishes.
2. Leave the app (do not swipe it away), lock the phone, walk for a few minutes, unlock.
   Within the hour Promop's request log should show a POST to `/api/v1/sdk/users/<id>/sync`
   with User-Agent `OpenWearablesHealthSDK/...`, without the app having been opened.
3. Leave the app in the background overnight. Next morning, after unlocking and using the
   phone for a while but before opening the app, look for uploads in the log again.
4. Open the app: "Data last sent" should be recent, and a new upload should appear at once.
5. To run the app's own background task on demand, pause a debug build in Xcode and enter
   `e -l objc -- (void)[[BGTaskScheduler sharedScheduler] _simulateLaunchForTaskWithIdentifier:@"org.phrame.promopsync.task.sync"]`

## Signing is required
The SDK keeps its tokens only in the Keychain. An unsigned build
(`CODE_SIGNING_ALLOWED=NO`) makes every Keychain write fail with -34018, the SDK
then reports "not signed in", and sync never starts, even though the server shows
the phone as connected. Build from Xcode (or without that flag) so the app is signed.
The app now says so on screen, and shows the SDK's own log lines under the status.
The same goes for the simulator command `xcodebuild -project PromopSync.xcodeproj -scheme PromopSync
-sdk iphonesimulator -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build`:
it is good for checking that the code compiles, not for syncing.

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
   `org.phrame.promopsync` with the HealthKit capability (and "HealthKit Background Delivery").
   Change `bundleIdPrefix` / `PRODUCT_BUNDLE_IDENTIFIER` in `project.yml` first if you want another id.
4. appstoreconnect.apple.com > Apps > + New App: iOS, name "PHRAME", that bundle id (the bundle id stays org.phrame.promopsync; only the name people see changes).
5. `scripts/testflight.sh <TEAM_ID>` archives and uploads (build number defaults to a timestamp).
6. App Store Connect > TestFlight: wait for processing, answer the encryption question if asked
   (the app declares none), then add testers. Internal testers (up to 100 people on your team) need
   no Apple review; external testers need a short beta review and a privacy policy URL.
7. Testers install the TestFlight app, accept the invite, open PHRAME, and enter the code
   from promop's Wearables tab.
Because the app reads health data, Apple's review will want the Health usage text and a privacy
policy that says what is shared and with whom.

## License
Licensed under the Apache License, Version 2.0; see [LICENSE](LICENSE) and [NOTICE](NOTICE).
Unless you state otherwise, any contribution you submit for inclusion is licensed the same way.
The PHRAME name and icon are not licensed for use as the name of a fork or a redistributed build.
