# Play Console: Data safety, permissions and AI content answers

Answers for OBD-Droid (`com.obddroid`), item by item in the order the Play Console asks. They are
written from the code on main as of 2026-12-17 (obd-jln.2; data flows rechecked for obd-jln.11) and
agree with [`docs/privacy-policy.md`](../privacy-policy.md). Google's guide to the form:
<https://support.google.com/googleplay/android-developer/answer/10787469>.

Rule used throughout: **if the app sends a piece of data off the phone, it is declared**, even when
the user configured the destination (their OpenAI key, their MQTT server). Over-declaring is not
penalised; under-declaring is. Data that stays on the phone is not "collected" in Play's sense and
is not declared.

**1.0 is built without CoPilot** (obd-jln.7): CoPilot ran on the OpenAI Assistants API, which OpenAI shut
down on 2026-08-26. It now runs on the Responses API with Conversations (obd-11k), and the review fixes it
waited on are done: P-2 (obd-jln.6), P-4 (obd-jln.8) and P-5 (obd-jln.9). `COPILOT_FEATURE` still stays off
in release builds (`app/build.gradle`) until the owner decides to turn it on; a release build with it on
also needs `COPILOT_REPORT_URL` or `COPILOT_REPORT_EMAIL`, or the build fails (P-4). A build without CoPilot hides every
way into CoPilot, sends nothing to OpenAI, and drops RECORD_AUDIO from the merged manifest
(`app/src/copilot-off/AndroidManifest.xml`). For a 1.0 upload, leave out the OpenAI rows, the CoPilot chat
data type, the RECORD_AUDIO declaration and Section 4; the answers below describe a build with CoPilot,
so an upload built with it on uses them as written.
The location answers also depend on the build: see "Location" below for a build with and without
`MAP_TILE_URL`.

When a feature that sends data off the phone, or a permission, is added or changed: update this
file, the privacy policy, and `DECLARED_PERMISSIONS` in
`app/src/test/java/com/obddroid/ManifestPolicyTest.java` in the same change. That test fails when
the manifest and the list drift apart.

## Where each piece of data goes (source for the answers)

| Data | Leaves the phone? | To | When |
|---|---|---|---|
| VIN | Yes | NHTSA vPIC (vpic.nhtsa.dot.gov), NHTSA recalls (api.nhtsa.gov) | Automatically once the VIN is read (decode); recall lookup when opened |
| VIN | Yes | Vehicle history (AutoCheck) proxy | Only in builds with `VEHICLE_HISTORY_PROXY_URL` set: when the user opens Vehicle History, and when the user opens the Open Recalls tab of the Recalls screen (`RecallService.fetchOpenRecalls`, which asks the same proxy for the AutoCheck report) |
| Make, model, year | Yes | NHTSA recalls | Recall lookup |
| Fault codes, scan results, sensor values, VIN | Yes | OpenAI (user's own API key) | CoPilot, off by default, after an in-app consent dialog |
| Full scan report as JSON (VIN, fault codes, freeze frames, sensor values, per-module results) | Yes | OpenAI Files (`/v1/files`, purpose `user_data`), then attached as a file input to the next CoPilot message for that vehicle, through the user's own API key | Builds with CoPilot only, and only when the user sends a CoPilot message with CoPilot switched on and its consent dialog accepted (`CoPilotConsent.allowsScanUpload`). The latest scan goes with that message, once; older scans are never sent on their own (`AgentCoPilotController.uploadScan`). It goes only when its VIN is known and is the VIN of the connected car (`VehicleScans`, obd-vgb2); the CoPilot tools that read scans follow the same rule and the same "Attach scan reports to CoPilot" switch. Nothing is uploaded when a scan finishes. Each file is recorded against the vehicle's conversation, and deleting that conversation, or Delete all conversations, deletes the file from the user's OpenAI account (`DELETE /v1/files/{id}`, obd-jln.6). A 1.0 build without CoPilot never uploads |
| CoPilot chat text (typed, or speech already turned into text) | Yes | OpenAI | CoPilot |
| CoPilot answer text | Yes | OpenAI text-to-speech | Spoken replies |
| Raw voice audio | Not by the app | Android's speech service (e.g. Google) receives it; the app gets only text | CoPilot voice input |
| Selected sensor values, optionally GPS position and speed | Yes | User's own MQTT server | Remote Telemetry, off by default |
| GPS position, speed | Through Remote Telemetry, a file the user shares, and (position only, to about 1 km) map tile requests | See the Remote Telemetry row above and the map row below | Track Mode / GPS telemetry are otherwise stored on the phone |
| Map area shown, which locates the phone | Yes (tile requests), only in builds with `MAP_TILE_URL` set | The tile provider in `MAP_TILE_URL` (never tile.openstreetmap.org) [owner: name it once chosen] | Track Mode and the GPS Telemetry tile, while they show a position. Each request names the zoom-15 tile around the current position (`MapTileHelper`), a square about 1.2 km wide at the equator and narrower further from it (about 0.9 km at 42° N) |
| No user data (vPIC database download) | Only the request itself | jsDelivr CDN (cdn.jsdelivr.net), for the pinned `@cardog/corgi` vPIC database (`DatabaseUpdateManager`) | Automatically at app start, at most every 30 days, on Wi-Fi only. Like every request it shows the phone's IP address; it carries no VIN or other user data, so it is not a Play data type |
| CoPilot answer report (reason, comment, the answer, the question before it, answer time, app version; no VIN) | Yes, sent by the user | Somnus Labs, posted over HTTPS to `COPILOT_REPORT_URL` in builds that set it (obd-jln.5); otherwise, or if posting fails, the mail app the user picks, addressed to `COPILOT_REPORT_EMAIL` | Report this answer, builds with CoPilot only |
| Exports, reports | Yes, sent by the user | App picked in the share sheet | Share/export |
| Crash logs, analytics, advertising ID | Never | No SDK for any of these is in the app | n/a |

## Section 1: Data collection and security

| Question | Answer | Why |
|---|---|---|
| Does your app collect or share any of the required user data types? | **Yes** | VIN, chat messages and location (through Remote Telemetry, and through map tile requests in builds with `MAP_TILE_URL`) leave the phone |
| Is all of the user data collected by your app encrypted in transit? | **Yes** | Every HTTP request is HTTPS only (`network_security_config.xml` refuses cleartext), and Remote Telemetry to the user's MQTT server always uses TLS (`RemoteTelemetryManager` builds the client with `sslWithDefaultConfig()`; there is no plaintext option, obd-jln.15) |
| Do you provide a way for users to request that their data is deleted? | **Yes** | No accounts and nothing on our servers. In the app: Settings > CoPilot > Delete all conversations (removes the conversations and the scan reports sent with them from OpenAI, and the conversations from the phone; if something cannot be deleted, for example offline, the app says so and deleting again retries it); clearing app storage or uninstalling removes everything else. The privacy policy says so |

Account creation: the app has none, so the account deletion URL requirement does not apply.

## Section 2: Data types

Answer **No** (not collected, not shared) for every type not listed below: Personal info (name,
email, user IDs, address, phone, race/ethnicity, political or religious beliefs, sexual
orientation), Financial info, Health and fitness, Photos and videos, Audio files, Music files,
Files and docs, Calendar, Contacts, App activity (page views, in-app search, installed apps, other
actions), Web browsing, App info and performance (crash logs, diagnostics, other performance data),
Device or other IDs.

Notes on the ones that look close:

- **Voice or sound recordings: No.** RECORD_AUDIO is declared for Android's `SpeechRecognizer`;
  the audio goes to the phone's speech service, and the app receives only the recognised text,
  which is declared under Messages. The app never stores or sends audio.
- **Files and docs: No.** Exports go only where the user sends them through the share sheet
  (user-initiated transfer, exempt).
- **Crash logs / Diagnostics: No.** No crash reporting or analytics SDK; logs stay on the phone.
- **Device or other IDs: No.** The app reads no device, advertising or Android ID. The VIN is a
  vehicle identifier and is declared under Personal info > Other info.

### Location > Approximate location, and Location > Precise location

| Question | Build with `MAP_TILE_URL` | Build without it |
|---|---|---|
| Collected | **Yes** | **Yes** |
| Shared | **Yes**: the map tile provider | **No** |
| Processed ephemerally | **No** | **No** |
| Required or optional | **Optional** | **Optional** |
| Purposes | **App functionality** | **App functionality** |

Both types, because the user can grant either precise or approximate location and the app uses
whichever it gets (GPS provider, falling back to the network provider).

How the answers were derived:

- **Collected, Yes**: Remote Telemetry can send GPS position and speed to the user's MQTT server, and
  in a build with `MAP_TILE_URL` every map preview sends tile requests that locate the phone.
- **Shared, the tile provider**: the tile URL names the zoom-15 tile around the current position.
  That tile is about 1.2 km wide at the equator and narrower elsewhere (about 0.9 km at 42° N), so
  it places the phone more finely than Play's 3 km² line for approximate location; it counts for
  **Precise** as well as Approximate.
  The provider is a third party that receives this as the app runs, so under the over-declare rule
  above the answer is **Yes**. A build without `MAP_TILE_URL` requests no tile at all
  (`MapTileConfig.isAvailable()`), and the MQTT server is one the user runs and configures, so
  there the answer stays **No**.
- **Processed ephemerally, No**: the tile request is used only to fetch the image, but Remote
  Telemetry delivers positions to a server that keeps them, so the type as a whole is not ephemeral.
- **Optional**: Track Mode, GPS telemetry and Remote Telemetry are all off until the user turns
  them on, and location is asked for only then.

### Personal info > Other info (VIN and vehicle diagnostic data)

| Question | Answer |
|---|---|
| Collected | **Yes** |
| Shared | **Yes**: NHTSA (VIN decoding, recalls), OpenAI (CoPilot chat and the scan report upload), vehicle history provider (Vehicle History and the Open Recalls tab, if built in) |
| Processed ephemerally | **No** (OpenAI keeps CoPilot conversations, and the scan reports sent in them, until the user deletes the conversations) |
| Required or optional | **Optional** |
| Purposes | **App functionality** |

Judgment call for the owner: Play has no vehicle category. The VIN can be linked to the owner
through registration records, so it is declared as personal info. Fault codes and sensor values
travel with it to OpenAI and are covered by the same line.

VIN decoding starts by itself when the VIN is read, so strictly it is not optional while the app is
online. Answer **Optional** anyway only if the owner adds a setting to turn online decoding off
(the offline database already decodes without it); otherwise answer **Required** for this type.
Recommended now: **Required**.

### Messages > Other in-app messages (CoPilot chat)

| Question | Answer |
|---|---|
| Collected | **Yes** |
| Shared | **Yes**: OpenAI, through the user's own API key |
| Processed ephemerally | **No** (stored as conversations in the user's OpenAI account) |
| Required or optional | **Optional** (CoPilot is off by default and asks for consent first) |
| Purposes | **App functionality** |

Builds with CoPilot and `COPILOT_REPORT_URL` also post answer reports to Somnus Labs (Section 4). In
those builds this type is collected by the developer as well: add **Purposes: App functionality**
(moderating AI answers) and keep **Optional**; reports are sent only when the user taps **Send report**.

The OpenAI API key and the MQTT login are credentials the user enters for their own accounts. They
are not a Play data type. They stay in `EncryptedSharedPreferences` (`obddroid_secure_prefs.xml`),
which is excluded from cloud backup and device transfer (`backup_rules.xml`,
`data_extraction_rules.xml`).

## Section 3: Permissions declarations (App content > Sensitive permissions)

From the manifest (`app/src/AndroidManifest.xml`). The merged debug manifest adds no permission
from a library (checked 2026-12-17; AndroidX's own `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` is
internal and is not a user permission).

| Permission | Kind | Use | Play declaration needed |
|---|---|---|---|
| BLUETOOTH_CONNECT | Runtime (12+) | Connect to the paired OBD adapter | No |
| BLUETOOTH_SCAN, `neverForLocation` | Runtime (12+) | `cancelDiscovery()` before connecting; the app lists paired adapters and never derives location | No |
| BLUETOOTH, BLUETOOTH_ADMIN (`maxSdkVersion 30`) | Normal | Same, Android 11 and below | No |
| ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION | Runtime | Track Mode and GPS telemetry only; requested when the user turns one on; foreground only, no ACCESS_BACKGROUND_LOCATION | No (foreground only). The location access form is only for background location |
| RECORD_AUDIO | Runtime | CoPilot voice input; requested on first tap of the microphone | No |
| POST_NOTIFICATIONS | Runtime (13+) | Connection and logging notification | No |
| FOREGROUND_SERVICE, FOREGROUND_SERVICE_CONNECTED_DEVICE | Normal | `CsvLoggingService` and `ScanOrchestrator` keep the adapter link and logging alive | **Yes**: foreground service declaration, see below |
| CHANGE_NETWORK_STATE | Normal | Satisfies the connectedDevice prerequisite for Wi-Fi adapters when Bluetooth permissions were not granted | No |
| ACCESS_NETWORK_STATE, INTERNET | Normal | Online features, Wi-Fi adapters | No |
| WAKE_LOCK | Normal | Dashboard and chart screens keep updating while open | No |
| WRITE_EXTERNAL_STORAGE (`maxSdkVersion 28`) | Runtime (9 and below) | Exports on Android 9 and below; Android 10+ uses MediaStore | No |

Not declared, on purpose (guarded by `ManifestPolicyTest`): READ_EXTERNAL_STORAGE,
FOREGROUND_SERVICE_DATA_SYNC (6 h daily cap on Android 15+), ACCESS_BACKGROUND_LOCATION,
FOREGROUND_SERVICE_LOCATION, FOREGROUND_SERVICE_MICROPHONE.

### Foreground service declaration (connectedDevice)

- **Type:** Connected device.
- **Tasks:** `CsvLoggingService` logs live OBD-II sensor data from the adapter while the user drives;
  `ScanOrchestrator` runs a full multi-ECU vehicle scan that can take several minutes. Both hold a
  live Bluetooth, USB or Wi-Fi link to an external OBD-II adapter plugged into the vehicle.
- **User impact if deferred or interrupted:** the adapter link drops, logging stops mid-drive and a
  scan aborts part way, so the user loses data and has to start again.
- **Started by:** the user (start logging, start a scan). A notification shows while either runs;
  the logging notification has a Stop action.
- **Video:** required by Play. Record on the S22 with a real adapter: start logging, lock the
  screen, show the notification and the log still growing, then stop it from the notification.
  (Owner or a phone-holding agent; not done here.)

## Section 4: AI-generated content (Developer Program Policy)

CoPilot generates text with an OpenAI model. Play requires an in-app way to report or flag
offensive AI output: <https://support.google.com/googleplay/android-developer/answer/13985936>.

- Every model answer in the CoPilot chat has a flag button (**Report this answer**). App-written
  messages (the welcome text, error notices) do not.
- The dialog explains that answers come from an AI model, offers reasons (Offensive or
  inappropriate, Unsafe advice, Wrong or misleading, Other) and an optional comment.
- **Send report** builds a report with the reason, comment, the answer, the question before it,
  the answer time (UTC) and the app version (never the VIN or the API key), and posts it as JSON over
  HTTPS to `COPILOT_REPORT_URL` from inside the app (`CoPilotReportSender`). Only when the endpoint
  answers 2xx does the app show **Report sent** and mark the answer **Reported**. If posting fails,
  it says so and offers **Send by email**.
- Builds without an endpoint, and the email fallback, open the report in the user's mail app
  addressed to `COPILOT_REPORT_EMAIL`, with subject and body in the `mailto:` URI (some mail apps
  drop `EXTRA_TEXT`). The answer is not marked then: the app cannot tell whether the mail was sent.
  A debug build with neither property opens the share sheet.
- **A release build with CoPilot fails** (`:app:checkCopilotReportTarget`, run before every release
  variant, so `bundleRelease` too) unless it has an https `COPILOT_REPORT_URL` or a
  `COPILOT_REPORT_EMAIL` address. A release build without CoPilot (1.0) has no report control and
  needs neither.
- The Reported mark lives with the chat on screen; CoPilotActivity does not reload past chats, so
  there is nothing to persist it with.
- Code: `features/copilot/data/CoPilotAnswerReport.java`, `CoPilotReportTarget`,
  `CoPilotReportSender`, `ChatMessageAdapter.bindReport`, `CoPilotActivity.showReportDialog`; tests
  in `CoPilotAnswerReportTest` and `CoPilotReportTargetTest`.

Before turning CoPilot on in release (owner, obd-1b0): set `COPILOT_REPORT_URL` to the report
endpoint (obd-jln.5; it needs an owner-run backend), or at least `COPILOT_REPORT_EMAIL` to a
monitored support address on the product domain (obd-0n9; tracked in obd-jln.4). Play's policy asks
for reporting from inside the app, so the endpoint is the target to aim for; the mail hand-off is
the fallback. Note: obddroid.com, named in docs/launch-plan.md, belongs to someone else
(docs/website/README.md); do not use support@obddroid.com. When the endpoint ships, update
docs/privacy-policy.md (the Report a CoPilot answer row and "does not send anything to Somnus Labs
servers") and the Messages answer in Section 2.

## Other App content answers

| Item | Answer |
|---|---|
| Privacy policy URL | The published copy of `docs/privacy-policy.md` (obd-0n9 picks the domain; interim page in docs/website/README.md) |
| Ads | **No**, the app contains no ads |
| App access | All features usable without an account. CoPilot needs the reviewer's own OpenAI key; give reviewers a test key or state that CoPilot is optional |
| Target audience | 18 and over (vehicle diagnostics; not designed for children) |
| News app | No |
| Government app | No |
| Financial features | None |
| Health | No |
