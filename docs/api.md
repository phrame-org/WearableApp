# Promop calls the apps make

Both apps (iOS `Sources/`, Android `android/`) use the same Promop routes, all under `{host}/api/v1/`.
Change one app's calls and this file together, so the two stay in step. Tests in `Tests/AccountAPITests.swift`
and `android/app/src/test/.../PromopApiTest.kt` hold each app to it.

| Step | Call | Auth | Notes |
|---|---|---|---|
| Check the server | `GET orgs/signup-directory/` | none | `[{name, slug}]`; also the organizations that take sign-ups |
| Sign up | `POST orgs/<slug>/patient-signup/` | none | `{email, password, given_name, family_name, own_app: true}` -> 201 `{person_id, email_verification_required}`; makes the patient record. 409 = account exists |
| Sign in | `POST auth/login/` | none | `{username: email, password, own_app: true}`; sets a session cookie. 403 `email_not_verified` until the emailed link is used |
| Patient record | `GET user/` | session | `{user: {person_id, own_patient_person_id}}`; Promop makes a patient record on first call if the account has none. Apps use `own_patient_person_id`, else `person_id`; both null = clinical staff with no patient record of their own |
| Code for this phone | `POST open-wearables/invitation-code/` | session | `{time_zone}` -> 201 `{code}` (8 characters, 15 minutes) |
| Redeem | `POST invitation-code/redeem` | none | `{code}` -> `{access_token, refresh_token, user_id}` |
| Refresh | `POST token/refresh` | none | `{refresh_token}` -> `{access_token}` |
| Summary | `GET sdk/users/<user_id>/wearable-summary/` | phone token | 30-day aggregates and daily values; 401 -> refresh once; 403 = record off |
| Recommendations | `GET patient-records/<person_id>/wearable-summaries/` | session | `{available, sections: {activity, sleep, body, cardiovascular: {summary, recommendations[]}}}` |
| Recommendations, phone token | `GET sdk/users/<user_id>/wearable-summaries/` | phone token | Same answer as the row above, for the phone's own record, so it does not lapse with a web session. Apps ask this first and fall back to the session route on a server without it (404) |
| Workouts | `GET sdk/users/<user_id>/workouts/` | phone token | `{workouts: [...]}`, newest first, last 90 days. Each: `{id, source, source_label, sources?, activity_type, activity_label, title, start, end, duration_minutes, distance_km, active_energy_kcal, avg_heart_rate, max_heart_rate}`; times ISO-8601 UTC, the last five and `title` may be null. A session more than one device recorded is one entry: `sources` is `[{source, source_label}]`, longest recording first (`source` is that one); absent from an older server. 404 (older server) = no workouts; 401 -> refresh once; 403 = record off |
| Workout tips | `GET sdk/users/<user_id>/workout-insights/?tz=<IANA zone>` | phone token | `{available, pending, insights: null \| {summary, recent, tips: [{kind, text}]}}`, written by AI on the server from the workouts of the last 30 days: `summary` is about those, `recent` about the last three days (may be empty), `kind` is `do_more`, `ease_off`, `keep_up` or `insight` (a tip of another kind or with no text is ignored, and at most four are shown). `tz` is the phone's zone, so "today" is the reader's. Asked only when the Workouts list has an entry. `pending` (still being written): ask again after 6 s, at most three more times, then keep what is on screen. `available: false` (no AI key), `insights: null`, 404 (older server, or sync off), 401/403 or any failure = no panel and no error. The same answer is served to a web session at `patient-records/<person_id>/workout-insights/`; the apps do not use it (it arrived with this route, and the tips are asked for only after `workouts/` answered this token) |
| Sign out | `POST auth/logout/` | session | |
| Delete account | `DELETE /api/patient-info/me/` (legacy prefix, no `v1`) | session | `{confirm: "DELETE"}` -> 200. Permanently deletes the account and its data. 403 = not a patient account |
| Health Connect sync (Android) | `POST sdk/users/<user_id>/sync` | phone token | `{provider: "health_connect", data: {records, sleep, workouts}}` -> 202. Records carry Health Connect ids so re-sending is harmless. Sent on a button tap (30 days) and every ~6 hours by a background worker (3 days) |
| Wearable connection status | `GET <garmin\|oura\|whoop>/connection/` | session | `{configured, connected, last_sync_at}` |
| Start connecting | `POST <garmin\|oura\|whoop>/oauth/start/` | session | `{authorize_url}`. The consent page must be shown in a browser holding the same session cookie (the apps use an in-app web view); Promop then returns it to `/?<service>=connected\|denied\|in_use\|error` |
| Disconnect | `DELETE <garmin\|oura\|whoop>/connection/` | session | `{disconnected, <service>_notified}` |
| Sync now (Oura, WHOOP) | `POST <oura\|whoop>/sync/` | session | `{person_id}` -> `{samples_created, ...}`. Garmin pushes by itself |
| Garmin full sync (past days) | `POST patient-records/sync-garmin/` | session | `{api_key?, remember?, days: 1-90}` -> `{samples_created, duplicates_skipped, replaced, start_date, end_date, datasets_failed, key_saved}`. Promop reads the patient's Garmin Connect through their own Personal API key (blank `api_key`: the saved one). Synchronous; can take a minute or two; 20 an hour |
| Saved Garmin key | `GET`, `DELETE patient-records/garmin-key/` | session | `{can_save, saved, saved_at, last_used_at}`; never the key |
