# OBD-Droid Privacy Policy

<!--
Draft for the Play listing and the product website (obd-0n9). Written from what the app does in
app/src/java as of version 0.1.0; checked against the code again for obd-jln.2 (2026-12-17).
Before publishing, the owner fills the bracketed fields (contact email, effective date) and
confirms the vehicle history line. When a feature that sends data off the phone is added or
changed, update the matching section here, docs/play/data-safety.md and the permission list in
app/src/test/java/com/obddroid/ManifestPolicyTest.java in the same change.
-->

**Effective date:** [date of first publication]
**App:** OBD-Droid (Android, package `com.obddroid`)
**Publisher:** Somnus Labs Inc. ("we", "us")
**Contact:** [privacy contact email]

OBD-Droid reads diagnostic data from your vehicle through an ELM327-compatible OBD-II adapter and
shows it on your phone. This policy explains what the app collects, where that data goes, and the
choices you have.

## The short version

- We do not run accounts, we do not run analytics or advertising, and the app contains no
  tracking or crash-reporting SDKs.
- Vehicle data, scan results, trip logs and settings are stored **on your phone**. We do not
  receive them.
- Some features send specific data to a third-party service (listed below). Apart from VIN
  decoding, which runs when the app reads your VIN, nothing is sent unless you use the feature.
- We do not sell or share personal information for advertising.

## What the app stores on your phone

| Data | Why |
|---|---|
| Live sensor readings (PIDs), fault codes (DTCs), freeze-frame data, readiness monitors | To display diagnostics and keep a scan history |
| Vehicle identification number (VIN), make, model, year read from the vehicle or decoded | To identify the vehicle, decode it and look up recalls |
| Vehicle history and saved scan reports | So you can review past scans |
| Track Mode sessions and GPS telemetry: sensor data with GPS position, speed and time | To show laps, routes and position alongside sensor data when you turn Track Mode or GPS telemetry on |
| Custom PID definitions | Your own sensor formulas |
| CoPilot conversation index (one conversation per vehicle VIN) | To continue a CoPilot conversation for that vehicle |
| Settings, including an OpenAI API key and Remote Telemetry server login if you enter them | To run those features; kept in the app's private storage, which other apps cannot read |
| Paired adapter name and address | To reconnect to your adapter |

This data stays on the device until you delete it, clear the app's storage, or uninstall the app.
Android's own backup service may include the app's data in your device backup to your Google
account if backup is turned on in your phone's settings; that backup is governed by Google's
terms, and you control it in Android settings.

## When data leaves your phone

Each item below happens only when you use the feature described, except VIN decoding, which
runs once the app has read the VIN from your vehicle (if the phone is offline, the app decodes the
VIN with its built-in database instead).

| Feature | Data sent | Sent to |
|---|---|---|
| VIN decoding | The VIN | U.S. NHTSA vPIC service (vpic.nhtsa.dot.gov) |
| Recall lookup | The VIN or the make, model and year | U.S. NHTSA recalls service (api.nhtsa.gov) |
| Vehicle history report, and the Open Recalls tab of the Recalls screen (only in app builds where this service is set up) | The VIN | The vehicle history service that provides AutoCheck reports [owner: confirm provider and who operates the endpoint; if Somnus Labs runs it, change the "does not send anything to Somnus Labs servers" line below] |
| CoPilot assistant (off by default; nothing is sent until you turn it on and accept its privacy notice) | Your chat messages, the vehicle data CoPilot reads to answer (for example fault codes, scan results, VIN), and, with your next message after a scan, that scan's full report (VIN, fault codes, freeze frames, sensor values) as a file | OpenAI, using the API key **you** enter. Conversations and the scan reports sent in them are kept in your OpenAI account until you delete them (deleting a conversation, or Settings > CoPilot > Delete all conversations, removes them from OpenAI and from the phone). OpenAI's terms and privacy policy apply to your key |
| CoPilot spoken replies | The text of CoPilot's replies | OpenAI text-to-speech, using your API key |
| CoPilot voice input | Your spoken request | Your phone's speech recognition service (for example Google), through Android's standard speech API; the app receives only the recognized text |
| Remote Telemetry (off by default) | The sensor values you select, which can include GPS position and speed if GPS telemetry is on and you select those fields | The MQTT server **you** configure, with the login you provide |
| Report a CoPilot answer | The reason you pick, your comment, the reported answer, the question before it, the answer time and the app version (never your VIN or API key) | Somnus Labs, sent from inside the app when you tap **Send report**, in app versions with a report service; otherwise the mail app you choose, where you see the full report before you send it [owner: keep only the line that matches the release build, obd-jln.5] |
| GPS map preview (Track Mode, GPS Telemetry; only in app builds where a map tile service is set up) | Map tile requests for the area shown, which reveal roughly where you are | The map tile service named on the map [owner: name the tile provider once one is chosen, obd-jln.12] |
| Vehicle database update | No personal data; the app downloads a VIN-decoding database file | jsDelivr CDN |
| Help videos | Opens a link | YouTube, in your browser or the YouTube app |
| Share / export a report | The report you chose to share | The app or person you pick in Android's share sheet |

Like any internet request, these services can see your device's IP address and the time of the
request. Their handling of data is covered by their own privacy policies.

The only thing the app ever sends to Somnus Labs is a CoPilot answer report, and only when you
choose to send one. Nothing else reaches Somnus Labs servers. [owner: once the report endpoint
ships (obd-jln.5) this is the text; until then, a build without it sends nothing to Somnus Labs and
reports reach us only by the email you send.]

## AI-generated answers

CoPilot answers are written by an OpenAI model and can be wrong, incomplete or inappropriate.
Do not rely on them for safety-critical repairs. Each answer has a **Report this answer** button
(the flag icon): choose a reason, add a comment if you like, and send the report. We use reports
to improve CoPilot's instructions and safeguards.

## Permissions

| Permission | Used for |
|---|---|
| Bluetooth / nearby devices | Finding and connecting to your OBD adapter |
| Location (precise or approximate, your choice) | Track Mode and GPS telemetry (position and speed alongside sensor data). Asked for only when you turn one of them on, used only while the app is open, never in the background. Bluetooth does not need it: the app lists your paired adapters and declares that it never derives location from Bluetooth |
| Microphone | CoPilot voice input, only while you are speaking to it. Asked for the first time you tap the microphone |
| Notifications | Showing connection status while the app keeps your adapter connected |
| Foreground service (connected device) | Keeping the adapter connection and data logging alive while you drive, with a notification showing |
| Keep awake | Keeping the dashboard and chart screens updating while they are open |
| Internet / network state | The online features listed above; Wi-Fi adapters |

USB adapters use Android's USB permission prompt, which appears when you plug the adapter in.

You can deny or revoke any permission in Android settings; the related feature stops working and
the rest of the app keeps working.

## Children

OBD-Droid is a vehicle diagnostics tool and is not directed at children under 13. We do not
knowingly collect personal information from children.

## Your choices

- Leave CoPilot and Remote Telemetry off, or turn them off at any time in Settings.
- Delete all CoPilot conversations, and the scan reports sent with them (on the phone and in your
  OpenAI account), in Settings.
- Remove your OpenAI API key or telemetry password in Settings.
- Clear the app's storage in Android settings to remove scan history, Track Mode sessions,
  saved reports and settings. Uninstalling removes all app data from the phone.
- Because we do not hold your data on our servers, there is nothing for us to delete or export on
  our side. For data held by a third-party service above, contact that service.

## Security

Data the app stores lives in its private storage on your phone, which Android does not let other
apps read. Requests to the services above use HTTPS. The app connects to a Remote Telemetry server
you configure only over TLS. Do not reuse a password for your telemetry server that you use
elsewhere.

## Changes

If this policy changes, we will update the effective date above and post the new version at the
same address. Material changes will also be noted in the app's release notes.

## Contact

Questions about this policy: [privacy contact email], Somnus Labs Inc.
