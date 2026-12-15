# Google Play listing draft: PHRAME Wearable Analytics

Package `org.phrame.promopsync` (same id as iOS). Fields map to Play Console. Replace the
bracketed items before pasting.

## Main store listing

**App name** (max 30): `PHRAME Wearable Analytics`

**Short description** (max 80):
`Send wearable and Health Connect data to your PHRAME care team account.` (70)

**Full description** (max 4000): use the App Store description in `app-store-listing.md`, with
these changes: "Apple Health on this iPhone" becomes "Health Connect on this phone", and the
background paragraph becomes: "Android decides when background apps run. If battery
optimisation stops the app, sending pauses until you open it again."

**Graphics** (in `play-store/`)
- App icon 512x512: `icon-512.png`
- Feature graphic 1024x500: `feature-graphic-1024x500.png`
- Phone screenshots: at least 2, 16:9 to 9:16, taken on the Pixel (Wearables tab, Settings).
  Use a demo account, not real health data.

**Category**: Health & Fitness. **Contact email**: support@phrame.org.
**Privacy policy URL**: [publish docs/privacy-policy.md and put the URL here]

## App content

- **Account deletion** (required for apps with accounts): in-app at Settings > Delete account.
  Web link to enter in Play Console: [a public page that explains how to delete, e.g. the privacy
  policy's "Keeping and deleting your information" section].
- **Ads**: No.
- **Target audience**: 18 and over. Not for children.
- **Content rating** (IARC questionnaire): category "Utility / reference"; answer No to violence,
  sexual content, language, controlled substances, gambling, user-generated content sharing and
  location sharing. Health data is not a rating question.
- **Health apps declaration**: tick "Health & fitness" features, "Medical" is not a medical
  device: it does not diagnose or treat. It does display AI-written summaries (say so).
- **Government app / financial features / news**: No.

## Health Connect permissions declaration (required)

Play asks why each permission is needed. Core use for all: "Reads the user's health data from
Health Connect, with their permission, to show it to them and send it to the PHRAME account they
chose, so the organisation they joined can see it. It is read-only; the app never writes to Health
Connect." Permissions: steps, resting heart rate, heart rate variability, oxygen saturation,
respiratory rate, VO2 max, floors climbed, active calories, weight, sleep, exercise, and
background read (to upload new samples without the app open). Be ready to show a screen recording
of the permission prompt and the Wearables screen.

## Data safety form

Same facts as the iOS App Privacy answers.

- **Collects data**: Yes. **Shares data with third parties**: No for advertising or sale. (Anthropic
  processes de-identified numbers on PHRAME's behalf as a service provider; that is not "sharing"
  under Play's definition, and the email is never sent to it.)
- **Data types collected**: Name, Email address, User IDs, Health info, Fitness info.
- **For each**: collected (not optional), purpose "App functionality" and "Account management";
  not used for advertising or marketing; not sold.
- **Encrypted in transit**: Yes (HTTPS). **Users can request deletion**: Yes (in app, and the web
  link above).

## Release steps (user)

1. Create or use a Play developer account. A new **personal** account must run a closed test with
   at least 12 testers for 14 days before production access; an **organization** account does not.
2. Create the app, enter the items above, then create the release.
3. Opt in to **Play App Signing**. Upload `app-release.aab` signed with your upload key
   (create it once with `keytool -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA
   -keysize 2048 -validity 10000`, keep a backup, then put `storeFile`, `storePassword`,
   `keyAlias`, `keyPassword` in `android/keystore.properties`, which git ignores, and run
   `gradle -p android bundleRelease`).
4. Increase `versionCode` in `android/app/build.gradle.kts` for every upload.
