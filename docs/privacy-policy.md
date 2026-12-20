# PHRAME Wearable Analytics: Privacy Policy

Last updated: DRAFT (set the date when published)

This policy covers the PHRAME Wearable Analytics app for iPhone and Android ("the app"). It builds on PHRAME's
general [Privacy and Security](https://phrame.org/privacy-security/) page, which also applies and
which describes how the PHRAME platform protects information. Where this policy and that page
differ about the app, this policy governs.

PHRAME is operated by HealthKey, Inc., 10897 S River Front Pkwy, Suite 550, South Jordan, UT 84095.
Contact: support@phrame.org.

## Who is responsible for your information

The app sends your information to a PHRAME server run for the organisation you joined (for example a
patient registry or care team). That organisation decides what is collected and why, and its own
privacy policy and consent choices apply. PHRAME acts as its service provider: it hosts and secures
the platform and handles information only on the organisation's instructions. Questions about your
permissions, or requests about your data, can go to that organisation or to support@phrame.org.

## What the app collects

**Account details.** Your name and email address, and a password (which the server stores in
protected form; the app does not keep it).

**Health data, only if you allow it.** On iPhone this is Apple Health; on Android it is Health Connect. The paragraphs below describe Apple Health; Health Connect works the same way.

**Apple Health data, only if you allow it.** When you grant access in the Health permission screen,
the app reads the Health data types you approve, such as steps, activity and exercise minutes, heart
rate and resting heart rate, heart rate variability, blood oxygen, respiratory rate, sleep, body
measurements and workouts. You choose which types to allow and can change that at any time in
Settings > Health > Data Access & Devices. The app never writes to Apple Health.

**Health Connect data on Android, only if you allow it.** When you grant access in the Health Connect
permission screen, the app reads only the types you approve: steps, resting heart rate, heart rate
variability, blood oxygen, respiratory rate, VO2 max, floors climbed, active calories, weight, sleep
and exercise sessions. For each exercise session it also sends the activity type, the title the
recording app gave it (which may be text you or that app wrote), its times, and, if you allow
Distance and Heart rate, its distance and its average and highest heart rate. Distance and Heart
rate are optional: if you decline them, workouts are sent without those figures. You can also allow it to read in the background so new data is sent without
opening the app. You can change or remove any permission at any time in Health Connect or in
Android Settings > Apps > PHRAME Wearable Analytics. The app never writes to Health Connect. Health
Connect data is used only to provide the health features described here and is not shared with
anyone except as described under "Who receives it".

**Wearable accounts you connect.** If you connect Garmin, Oura or WHOOP, you approve the connection
on that company's own page. Their data (for example sleep, heart rate and activity) is then sent to
your PHRAME record. PHRAME does not receive your wearable password.

**Sync information.** The app keeps on your phone a few settings: the server address, your account
email, the time of the last upload and a marker of what has already been sent. Sign-in tokens are
kept in the iOS Keychain, or in Android's app-private storage, which other apps cannot read.

The app does not collect your location, contacts, photos, advertising identifier or browsing activity,
and contains no advertising or third-party analytics.

## How information is used

- To show you and, as you have permitted, your organisation's care team or researchers your activity,
  sleep and vital-sign trends, and written recommendations based on them.
- To run the app: keeping you signed in, syncing in the background, and reminding you to open the
  app if nothing has been sent for a day.

Your information is **not** sold, rented, used for advertising or marketing, used to build profiles,
or used to train AI models. It is not shared with data brokers. Health data from Apple Health and
Health Connect is used only to provide the health features described here.

## Who receives it

- The organisation you joined, and clinicians or researchers it authorises.
- PHRAME, as processor, and its infrastructure providers: Google Cloud for hosting, and SendGrid
  for service emails (which never contain health information). The full list is on the
  [Privacy and Security](https://phrame.org/privacy-security/) page.
- Anthropic, which provides the AI model (Claude) that writes the short summary and suggestions
  above each Wearables section, when your organisation has turned that on. PHRAME's server, not the
  app, sends it only numbers under their metric labels (for example "median daily steps"), with no
  name, email, identifier, date or diagnosis; your email address is never sent to Anthropic. Anthropic processes them on PHRAME's behalf and does
  not use them to train its models. The summaries are labelled as AI-written and are not medical
  advice.
- Garmin, Oura or WHOOP, only to the extent that you connect them (the app asks them for your data;
  it does not send your Health data to them).

Information is encrypted in transit and at rest. Access is role-based and recorded in a
tamper-evident audit log.

## Keeping and deleting your information

You can delete your account in the app at any time: **Settings > Delete account**. This removes
your account and the health data stored with it from the live database immediately, and from
backups within 30 days. Records of your consent choices, and the audit log entry that a deletion
took place, are kept as described in the Privacy and Security page; they hold no health data.

Disconnecting in the app stops syncing from this phone and signs you out without deleting the data
already sent. To remove it, delete your account or ask your organisation. To stop Garmin, Oura or
WHOOP sending data, disconnect them in the app or in that company's own settings.

You can also download your record as a PDF or FHIR file from your portal.

## Your rights

Depending on where you live, you may have the right to access, correct, download or delete your
information, to withdraw permissions, and to complain to a data protection authority. Contact the
organisation you joined, or support@phrame.org, and PHRAME will help the organisation respond.

## Children

The app is not directed to children under 13 and PHRAME does not knowingly collect their
information through it.

## Changes

If this policy changes in a way that affects how your information is handled, the date above will
change and, where required, your organisation will be told in advance.

## Contact

HealthKey, Inc. (PHRAME), 10897 S River Front Pkwy, Suite 550, South Jordan, UT 84095.
Email: support@phrame.org
