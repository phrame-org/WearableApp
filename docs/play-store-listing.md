# Google Play listing draft: PHRAME Wearable Analytics

Fields in **bold** map to Play Console. Limits are Google's. Bracketed items need filling in.
Reuses `docs/app-store-listing.md` and `docs/privacy-policy.md`.

## Building the release bundle

One-time, create the upload key **outside the repo** and back it up (a password manager, plus a copy
somewhere safe). Play App Signing holds the real signing key; this is only the upload key.

```bash
keytool -genkeypair -v -keystore ~/phrame-upload.jks -alias phrame-upload \
  -keyalg RSA -keysize 2048 -validity 10000
```

Then add to `~/.gradle/gradle.properties` (not the repo):

```
PHRAME_UPLOAD_STORE_FILE=/Users/<you>/phrame-upload.jks
PHRAME_UPLOAD_STORE_PASSWORD=...
PHRAME_UPLOAD_KEY_ALIAS=phrame-upload
PHRAME_UPLOAD_KEY_PASSWORD=...
```

Build, with JDK 17 (lint fails on JDK 27, which Homebrew installs by default):

```bash
gradle -p android bundleRelease
```

Output: `android/app/build/outputs/bundle/release/app-release.aab`. Upload it. Also upload
`android/app/build/outputs/mapping/release/mapping.txt` (Play Console, App bundle explorer, Downloads)
so crash traces are readable. Raise `versionCode` in `android/app/build.gradle.kts` for every upload.

## Main store listing

**App name** (max 30): `PHRAME Wearable Analytics` (25)

**Short description** (max 80):
`Send your wearable and Health Connect data to your PHRAME care team.` (68)

**Category**: Health & Fitness. **Tags**: Health, Fitness tracking.

**Contact email**: support@phrame.org. **Website**: https://phrame.org
**Privacy policy URL**: [publish docs/privacy-policy.md and put the URL here]

**Full description** (max 4000):

```
PHRAME Wearable Analytics sends the activity, sleep and vital-sign data from your wearables to your
PHRAME account, so the organisation you joined, such as a patient registry or care team, can see
how you are doing between visits.

HOW IT WORKS
• Create a PHRAME account or sign in, choosing the organisation you belong to.
• Connect Health Connect on this phone. You choose which types of data to share.
• Connect Garmin, Oura or WHOOP if you use them. You approve each one on that company's own page.
• The app then sends new data in the background. Open it any time to see when data was last sent
  and to send everything again.

WHAT YOU SEE
• A tile for each connected device, with your recent activity, sleep, body and heart measures.
• Optional AI features, off unless you turn them on: a short AI-written summary above each section
  and tips about your workouts, written by Claude from Anthropic. Not medical advice.
• Tap any measure for its full chart.

YOUR DATA, YOUR CONTROL
• Nothing is read until you grant access, and you can change it at any time in Health Connect.
• Your information is never sold, never used for advertising, and never used to train AI models.
• Disconnect a device whenever you like.
• Delete your account in the app and your data is removed.

IMPORTANT
• This app is not a medical device. It does not diagnose or treat any condition and does not
  replace advice from your clinician. The AI-written summaries can be wrong: check with your
  care team before acting on them.
• You need an account with a PHRAME organisation.
• Health Connect must be installed (built in on Android 14 and later). Android may pause background
  sending if you restrict the app's battery use; open the app to catch up.

PHRAME is open-source health-data infrastructure used by patient organisations and researchers.
Privacy and security: phrame.org/privacy-security
```

**Release notes** (What's new): `First release.`

## Graphics (you supply)

- **App icon**: `play-store/icon-512.png` (512x512).
- **Feature graphic**: `play-store/feature-graphic.png` (1024x500). Both come from
  `scripts/make_play_graphics.py`.
- **Phone screenshots**: 2 to 8, 16:9 or 9:16, each side 320 to 3840 px. Take them from an Android
  emulator or phone: onboarding, Wearables tiles, Settings, Health Connect permission sheet.
  The `appstore-screenshots/` images are iPhone frames and will not do.

## App content

- **App access**: restricted. Give the demo account (same as the App Store one):
  Server `https://promop.phrame.org` (default). Email [DEMO EMAIL], password [DEMO PASSWORD].
  Instructions: sign in with "I have an account", choose Health Connect, allow permissions.
- **Ads**: No ads.
- **Target audience**: 18 and over. Not a Designed for Families app.
- **Content rating**: answer No to everything except health information; expect Everyone/low.
- **Government app / Financial features**: No / none. **News app**: No.
- **Health apps declaration**: Health and fitness data collection. Not a medical device;
  no diagnosis or treatment.

## Data safety form

Data **collected**, all "linked to the user", **not** for tracking, **not** optional-but-collected
by default except where noted. Purpose for each: **App functionality** (and Account management for
name/email).

| Play category | Data type | Shared? | Notes |
|---|---|---|---|
| Personal info | Name | Yes, with the user's organisation | |
| Personal info | Email address | Yes, with the user's organisation | Never sent to Anthropic |
| Health and fitness | Health info | Yes, with the user's organisation | Sleep, heart rate (including a workout's average and highest heart rate), HRV, SpO2, respiratory rate, VO2 max |
| Health and fitness | Fitness info | Yes, with the user's organisation | Steps, floors, calories, exercise, and each workout's type, title, times, distance and energy |
| Health and fitness | Weight (Health info) | Yes, with the user's organisation | |

Answer the security questions: data **encrypted in transit** (HTTPS): Yes. **Users can request
deletion**: Yes. Account deletion web URL: [URL where a user can request deletion, or support@phrame.org
page]. The "shared" answers cover the organisation the patient joined. Anthropic receives figures
only if the user turns on "AI summaries and workout tips" in Settings (opt-in, off by default, with a
disclosure and a confirmation), and processes them on PHRAME's behalf (service provider), which Play
does not count as sharing. See "AI summaries and workout tips" in `docs/privacy-policy.md`.
Do not tick advertising, analytics or "sold".

## Health Connect permissions declaration

Play Console asks for a use case per permission. All are read-only and used only to show the patient
their trends and to send them to the organisation they joined.

| Permission | Justification |
|---|---|
| READ_STEPS | Daily step count tile and chart. |
| READ_FLOORS_CLIMBED | Daily activity tile and chart. |
| READ_ACTIVE_CALORIES_BURNED | Daily activity tile and chart. |
| READ_EXERCISE | Exercise minutes and the Workouts tab: each session's type, title and times. |
| READ_DISTANCE (optional) | Distance of each workout in the Workouts tab. Optional: workouts are listed without it if declined. |
| READ_HEART_RATE (optional) | Average and highest heart rate of each workout in the Workouts tab. Optional: workouts are listed without it if declined. |
| READ_SLEEP | Sleep duration and stages tile and chart. |
| READ_RESTING_HEART_RATE | Heart section tile and trend. |
| READ_HEART_RATE_VARIABILITY | Heart section tile and trend. |
| READ_OXYGEN_SATURATION | Vitals tile and trend. |
| READ_RESPIRATORY_RATE | Vitals tile and trend. |
| READ_VO2_MAX | Fitness tile and trend. |
| READ_WEIGHT | Body measures tile and trend. |
| READ_HEALTH_DATA_IN_BACKGROUND | Sends new samples to the patient's PHRAME account without the
  app being open (a periodic WorkManager job). Without it the registry would only see data from days
  the patient opened the app. |

Privacy policy for Health Connect: the policy URL above. The in-app rationale screen and the
Android 14 permission-usage screen are already in the manifest.

## Release track

Upload to **Internal testing** first and install from the Play link on a real phone with Health
Connect to check permissions, sync and Garmin before promoting to Production. This is an organisation account, so the 12-tester closed test for new personal accounts should not
apply; confirm in Play Console.

## Open items before submitting

- **Account deletion**: done in the app (Settings > Delete account). Play also asks for a web page
  where a user can request deletion without the app: publish one (it can be a section of the privacy
  policy page saying "email support@phrame.org from your account address") and enter its URL in the
  Data safety form.
- Publish the privacy policy and fill the URL above.
- Demo account, screenshots, feature graphic, contact name and phone.
