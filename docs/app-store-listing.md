# App Store listing draft: PHRAME Wearable Analytics

Fields in **bold** map to App Store Connect. Character limits are Apple's. Check the bracketed
items before pasting.

## App information

**Name** (max 30): `PHRAME Wearable Analytics` (25)

**Subtitle** (max 30): `Share wearable data with care` (29)

**Category**: Primary Health & Fitness. Secondary Medical, if you want it.

**Keywords** (max 100, comma-separated, no spaces):
`wearable,garmin,oura,whoop,apple health,sleep,heart rate,activity,registry,patient,research`
(91)

**Promotional text** (max 170, can be changed without a new review):
`Connect Apple Health, Garmin, Oura or WHOOP to your PHRAME account so your care team can see your activity, sleep and vitals.` (125)

**Support URL**: `https://phrame.org` [or a dedicated support page]

**Privacy Policy URL**: [publish docs/privacy-policy.md and put the URL here]

**Age rating**: answer "No" to everything except medical/health information, which is "Infrequent".
Expect 4+ or 12+.

## Description (max 4000)

PHRAME Wearable Analytics sends the activity, sleep and vital-sign data from your wearables to your
PHRAME account, so the organisation you joined, such as a patient registry or care team, can see
how you are doing between visits.

HOW IT WORKS
• Create a PHRAME account or sign in, choosing the organisation you belong to.
• Connect Apple Health on this iPhone. You choose which types of data to share.
• Connect Garmin, Oura or WHOOP if you use them. You approve each one on that company's own page.
• The app then sends new data in the background. Open it any time to see when data was last sent
  and to send everything again.

WHAT YOU SEE
• A tile for each connected device, with your recent activity, sleep, body and heart measures.
• Optional AI features, off unless you turn them on: a short AI-written summary above each section and tips about your workouts, written by Claude from Anthropic. Not medical advice.
• Tap any measure for its full chart.

YOUR DATA, YOUR CONTROL
• Nothing is read until you grant access, and you can change it at any time in Settings > Health.
• Your information is never sold, never used for advertising, and never used to train AI models.
• Disconnect a device whenever you like.
• Delete your account in the app (Settings > Delete account) and your data is removed.

IMPORTANT
• This app is not a medical device. It does not diagnose or treat any condition and does not
  replace advice from your clinician. The AI-written summaries can be wrong: check with your
  care team before acting on them.
• You need an account with a PHRAME organisation. Sign-up is in the app for organisations that
  accept it.
• iOS decides when background apps run. If you swipe the app away in the app switcher, or turn off
  Background App Refresh, sending pauses until you open it again. The app reminds you if nothing
  has been sent for a day.

PHRAME is open-source health-data infrastructure used by patient organisations and researchers.
Privacy and security: phrame.org/privacy-security

## What's New (version 1.0.0)

`First release.`

## App Review notes

Paste into **App Review Information > Notes**. Fill the demo account fields in the same section.

```
PHRAME Wearable Analytics sends a patient's Apple Health data, and data from wearables they
connect (Garmin, Oura, WHOOP), to their PHRAME (Promop) account, which belongs to an organisation
the patient has joined. It is a data-collection client; it is not a medical device and gives no
diagnosis.

DEMO ACCOUNT
Server: https://promop.phrame.org (the app's default; nothing to type)
Email: [DEMO EMAIL]
Password: [DEMO PASSWORD]
The account is verified and already has a patient record. Please use this account rather than
creating one, as new sign-ups need email verification.

TO TEST
1. Launch the app. On the first screen keep the default server and tap "Continue", choose
   "I have an account" and sign in with the demo account.
2. Choose Apple Health and tap "Continue". The system's Health permission sheet follows; allow the
   types you wish. The app reads Health data; it never writes to it.
3. The Sync tab then shows "Connected to Promop". On a simulator or a device with no Health data,
   it will say that no data has been sent yet. Open the Health app and add a few samples (for
   example steps), then return and tap "Sync now".
4. The Wearables tab shows tiles for the connected devices. The Settings tab shows the account and
   the Garmin, Oura and WHOOP connections. Connecting those needs an account at each company, so
   they cannot be exercised without one; the connection pages are the companies' own.

ACCOUNT DELETION (guideline 5.1.1(v))
Settings tab > Delete account > confirm. This permanently deletes the account and its data on the
server and returns the app to its first screen. Please do not delete the demo account unless you
need to test this; if you do, tell us and we will restore it.

HEALTH DATA (guideline 5.1.3)
Health data is used only to show the patient their trends and to share it with the organisation
they joined, as they have permitted. It is not used for advertising or marketing, not sold, and
not used to train AI models. The privacy policy is at [PRIVACY URL].

AI SUMMARIES AND WORKOUT TIPS (guidelines 2.1 and 5.1.2(i))
These are opt-in and OFF by default. The app does not ask about them during sign-up.
To turn them on: Settings tab > AI features > "AI summaries and workout tips" (or the row of that
name at the top of the Wearables tab). Before anything is sent, a screen names Anthropic (Claude),
lists the data sent and why, links the privacy policy and asks you to confirm ("Turn on"). Turning
the switch off removes the text at once. While off, the server sends nothing to Anthropic.

The text is written by Claude, a large language model from Anthropic, run by the PHRAME server (the
app never contacts Anthropic). Sent: 30-day figures for activity, sleep, body, heart and walking
measures, their newest three days and 7-day averages, and workout totals and recent workouts (type,
how many days ago, time of day, minutes, distance, heart rate, energy). Not sent: name, email
address, identifiers, dates, diagnoses, device names or workout titles. The fixed instructions, the
same for every user, say that many users have cancer or are in treatment. Each summary and tip is
labelled as AI-written and not medical advice.

BACKGROUND MODES
The app uses background fetch and processing, plus HealthKit background delivery, only to upload
new Health samples to the patient's PHRAME account when iOS wakes it. It uses no location, audio
or VoIP background modes.

CONTACT
[NAME], [PHONE], support@phrame.org
```

## Still to decide or supply

- **Demo account**: create a verified patient account on the production server with a few days of
  sample data (Apple Health data cannot be pre-loaded for the reviewer's device). Leave the AI
  switch off, so the reviewer sees the opt-in.
- **AI opt-in needs the server**: the switch appears only once the production server has the
  `ai-consent` route. Deploy it before submitting, or the reviewer notes above do not apply.
- **Privacy policy link in the app**: it opens `docs/privacy-policy.md` on GitHub (`main`). Publish
  the policy, then change the URL in `Sources/AIConsent.swift` and `AiConsent.kt` if it lives elsewhere.
- **Screenshots**: 6.9-inch iPhone (1320x2868) is required. 5 or 6 shots: Sync, Wearables tiles,
  Settings, onboarding, Health permission sheet.
- **App Privacy answers**: match `Sources/PrivacyInfo.xcprivacy`. Health, Fitness, Email, Name,
  linked to the user, not used for tracking, purpose App Functionality. The AI summaries and tips
  (opt-in) add no new data type and no new purpose: they are generated on the PHRAME server from
  figures sent without name, email, identifier, date or diagnosis, which Anthropic processes on
  PHRAME's behalf and does not keep to train models. Apple counts data a third party handles for
  you as collected, so the answers stay Health and Fitness, linked, not tracking, App Functionality,
  and the privacy policy names Anthropic. Do not tick "Third-party advertising", "Developer's
  advertising" or "Analytics". **Confirm before submitting** that PHRAME's Anthropic agreement
  excludes training on API data and sets the retention you want, since the listing and policy
  promise that.
- **Export compliance**: already declared (`ITSAppUsesNonExemptEncryption` is false).
- **Content rights, copyright line**: `2026 HealthKey, Inc.`
